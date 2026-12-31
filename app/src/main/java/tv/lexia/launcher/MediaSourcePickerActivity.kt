package tv.lexia.launcher

import com.nuvio.tv.LeXiaPlayerActivity
import com.nuvio.tv.data.repository.LeXiaLeft
import com.nuvio.tv.data.repository.LeXiaProgress
import com.nuvio.tv.domain.model.Subtitle as NuvioSubtitle
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.nuvio.tv.LeXiaNuvio
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * "Oynat" on a film page: asks the installed add-ons for sources and plays one.
 *
 * With Ayarlar › Oynatma › "En iyi kaynağı kendiliğinden aç" on, the most fitting source starts
 * by itself and this list is what Back from the player returns to. A series first shows its
 * episodes; the player asks for the next episode when one ends.
 */
class MediaSourcePickerActivity : Activity() {

    companion object {
        private val sourceQuality = Regex("""(?i)\s*[-–|·]?\s*(\d{3,4}p|4k|2160p|uhd|fhd|hd|sd|cam)\b.*$""")

        /**
         * The site a source is from, as the list shows it and [SourceMemory] keeps it ("Anthology"):
         * its own name, or its add-on's when the name is just the film's title. Also for Sinema
         * Gecesi and the trailer's end card, which weigh the same sources ([Reference]).
         */
        internal fun siteName(stream: MediaStream, filmTitle: String): String {
            val tr = Locale.forLanguageTag("tr-TR")
            val raw = stream.name.replace('\n', ' ').trim()
            val base = raw.substringBefore(" - ").trim().replace(sourceQuality, "").trim().ifBlank { raw }
            val filmName = filmTitle.trim().lowercase(tr)
            val isFilm = filmName.isNotBlank() && base.lowercase(tr).let { it == filmName || it.startsWith(filmName) }
            return Names.shown(if (isFilm || base.isBlank()) stream.addonName.trim().ifBlank { base } else base)
        }

        private const val EXTRA_FILM = "media.pick"
        private const val EXTRA_RESUME = "media.resume"
        private const val REQUEST_PLAY = 41
        /** Source tiles in a row. */
        private const val GRID_COLUMNS = 6
        /** İki kaynak yarışı: how long the two sources get to answer before the better one is played anyway. */
        private const val RACE_MS = 2_500L
        /** An answer this close to [RACE_MS] is the time running out, not a refusal. */
        private const val REFUSED_EDGE_MS = 300L
        /** Yesterday's source asked again for "Devam et": its whole redirect chain, each step within [RACE_MS]. */
        private const val OLD_SOURCE_MS = 10_000L
        /** Once the first sources are in, how long the rest get before the best so far is played. */
        private const val AUTO_WAIT_MS = 7_000L
        /** A source that shows no picture in this long is given up (slow first start of the TV included). */
        private const val QUICK_FAIL_MS = "25000"
        /** The list is drawn again at most this often while add-ons answer ([renderSoon]). */
        private const val RENDER_GAP_MS = 900L
        /** ...and not until the remote has been still this long. */
        private const val KEY_CALM_MS = 450L
        /** How often the waiting line counts on ([waitBeat]). */
        private const val WAIT_BEAT_MS = 1_000L
        private const val MEMORY_SIZE = 60
        /** After an automatically chosen source fails: how many more are tried by themselves. */
        private const val MAX_AUTO_RETRIES = 2
        /** "Devam et": the viewer asked to go on, not to choose; more sources are tried before the list. */
        private const val MAX_RESUME_RETRIES = 4
        /** The moment between two tries; the curtain ([showCurtain]) is up, there is nothing to read. */
        private const val RETRY_PAUSE_MS = 900L
        /** ":season:episode" at the end of an episode's id. */
        private val EPISODE_END = Regex(":(\\d{1,9}):(\\d{1,9})$")
        /** [com.nuvio.tv.LeXiaRescue.at]. */
        private val EPISODE_AT = Regex("(\\d+):(\\d+)")

        /** [resumeEpisode] ("tt…:2:5"): a series opens straight on that episode's sources. */
        fun open(activity: Activity, film: Pick, resumeEpisode: String = "") {
            activity.startActivity(
                Intent(activity, MediaSourcePickerActivity::class.java)
                    .putExtra(EXTRA_FILM, film.toJson().toString())
                    .putExtra(EXTRA_RESUME, resumeEpisode)
            )
            activity.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }
    }

    /** Why a source would start without the viewer picking it. */
    private enum class Auto { NO, BEST, NEXT_EPISODE }

    /**
     * One opening of the player for [key] from [stream], at [from] ms into it: whether its picture
     * came ([seen]), a minute of it was watched ([watched]) and it was watched to the end
     * ([finished]). Only what really played is learned: a source that never opened, or one
     * looked at for a moment, leaves no "İzlediklerim" entry, no taste and no "Devam et" source.
     */
    private class Session(val key: String, val film: Pick, @Volatile var stream: MediaStream, val from: Long, val done: Boolean) {
        val opened = System.currentTimeMillis()
        /** What the player was opened with; [stream] is what it plays from now. */
        val first = stream

        /** At [place] a minute of it was watched: on from where it began, or anew after going back towards the beginning. */
        fun minuteAt(place: Long) = place >= from + 60_000L ||
            place in 60_000L..from - 60_000L && System.currentTimeMillis() - opened >= 60_000L

        @Volatile var seen = false
        /** Its source kept stopping: "Devam et" opens another one next time. */
        @Volatile var rough = false
        /** Its site's record was written as the player was left ([left]). */
        @Volatile var learned = false
        @Volatile var watched = false
        @Volatile var finished = false
    }

    /** The picture came: "Devam et" starts this source again next time. */
    private fun seen(s: Session) {
        if (s.seen) return
        s.seen = true
        keepSource(s)
    }

    /** What the next "Devam et" goes by; read when the thread runs, so what is written last is the latest. */
    private fun keepSource(s: Session) {
        val app = applicationContext
        Thread { synchronized(s) { SourceMemory(app).playedFrom(s.key, s.stream, s.rough) } }.start()
    }

    /**
     * The player was left, playing [key] ([LeXiaLeft]): what "Devam et" goes on from there, and whether it kept
     * stopping. Left with the Home key this page hears of nothing else (Android closes it too), so the site's
     * record is written here as well.
     */
    private fun left(s: Session, key: String, now: LeXiaLeft) {
        val app = applicationContext
        val there = MediaStream(now.addonName, now.name, now.description.take(400), now.url, now.headers, emptyList())
        if (key == s.key) {
            s.stream = if (!now.changed) s.first else known(now.url, now.addonName, now.name)?.let { if (it.url == now.url) it else it.copy(url = now.url, headers = now.headers) } ?: there
            // The player tells of it only once its picture came.
            s.seen = true
        }
        if (now.silent) s.learned = true
        val site = sourceName(s.first)
        val kind = kindName
        Thread {
            val online = now.playedMs > 0 && PlayFailure.online(app)
            synchronized(s) {
                val memory = SourceMemory(app)
                if (key == s.key) {
                    s.rough = !now.changed && online && memory.stopping(site, now.playedMs, now.stalls, now.stallMs)
                    memory.playedFrom(key, s.stream, s.rough)
                } else memory.playedFrom(key, there)
                if (now.silent) {
                    val shook = online && memory.playback(site, now.playedMs, now.stalls, now.stallMs)
                    memory.played(site, heal = !shook)
                    if (!now.changed) memory.kindPlayed(site, kind, ok = !shook)
                }
            }
        }.start()
    }

    /** A source of this page (or of the episode gone on to) by what the player calls it. */
    private fun known(url: String, addonName: String, name: String): MediaStream? {
        val all = streams + heldPart.orEmpty() + lent
        return all.firstOrNull { it.url == url }
            // Its own list looked again (after a quarter of an hour): the same source, a new address.
            ?: all.firstOrNull { it.addonName == addonName && it.name == name.take(120) }
    }

    /** A minute of it was watched (or all of it): İzlediklerim and the taste learn it, once per opening. */
    private fun watched(s: Session) {
        seen(s)
        if (s.watched) return
        s.watched = true
        val app = applicationContext
        Thread {
            try {
                WatchHistory(app).played(s.film)
                Taste.sound(app, s.film, s.stream.tags.turkish)
            } catch (_: Throwable) {
            }
        }.start()
    }

    private val repository by lazy { MediaAddonRepository(this) }
    private val nuvioRepository by lazy { NuvioJsRepository(this) }
    private val prefs by lazy { Prefs(this) }
    private val ui by lazy { Ui(this) }
    private val playback by lazy { MediaPlaybackStore(this) }
    private val sourcePrefs by lazy { applicationContext.getSharedPreferences("media_source_picker", MODE_PRIVATE) }
    private val worker = Workers.cached()
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var film: Pick
    /** The title's IMDb id ("tt…"): what Stremio add-ons look it up by. Looked up when the film list has none. */
    private var imdb = ""
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var scroll: WholePage
    private lateinit var status: TextView
    private lateinit var sourceControls: LinearLayout
    private lateinit var sortButton: TextView
    private lateinit var groupButton: TextView
    private lateinit var sleepButton: TextView
    private lateinit var allButton: TextView
    private var sortByQuality = true
    private var groupByProvider = true

    /** Every search gets a number; an answer to an older search is dropped. */
    private var generation = 0
    private val running = ArrayList<Future<*>>()
    private var searching = false

    private var episodes: List<MediaEpisode> = emptyList()

    /** "Tüm kaynaklar" was pressed: this page searches everywhere, not only the favourite. */
    private var skipFavorite = false
    /** Runs the last search again (for "Tüm kaynaklar"). */
    private var rerun: (() -> Unit)? = null
    /** The film (its key) whose sources were already looked for again after they stopped opening. */
    private var researchedFor = ""
    /** The next search asks the add-ons again: joined to the last one, it brought the same dead addresses back (28 Aralık). */
    private var askAnew = false
    /** Why a source would not open while the search still ran: once it is over and nothing else came, looked for again ([settled]). */
    private var againWhy = ""

    /** The favourite provider (Ayarlar › Oynatma) this search keeps to; "" for none. */
    private val favoriteId: String get() = if (skipFavorite) "" else prefs.favSource
    private val favoriteName: String get() = if (skipFavorite) "" else prefs.favSourceName

    private fun isFavorite(stream: MediaStream) =
        favoriteName.isNotBlank() && stream.addonName.trim().equals(favoriteName.trim(), ignoreCase = true)
    /** The season on screen; -1 until one is chosen (then the last watched, or the first real season). */
    private var season = -1
    /** The episode whose sources are on screen: its place in [episodes], or -1 (a film, or typed numbers). */
    private var episodeIndex = -1
    private var typedSeason = 0
    private var typedEpisode = 0

    private var streams: List<MediaStream> = emptyList()
    /** Sources left out for a picture below the lowest wanted (their addresses, counted once). */
    private val lowHidden = HashSet<String>()
    /** Sources whose file says it is another episode or film (WrongFile): off the list unless nothing else came. */
    private val wrongHidden = ArrayList<MediaStream>()
    /** Subtitles from subtitle add-ons (OpenSubtitles and the like); they go with whichever source is played. */
    private var addonSubtitles: List<MediaSubtitle> = emptyList()
    private var playbackTitle = ""
    private var mediaKey = ""
    /** Sources that would not play here: address → why, in plain words. */
    private val failed = HashMap<String, String>()
    /** The last source that would not open: the same file from another add-on is tried next. */
    private var lastFailedFile: MediaStream? = null
    /** Why the last one would not play; shown above the list. */
    private var lastFailure = ""
    /** The source playing now was chosen by LeXia, not by the viewer: should it fail, the next is tried. */
    private var autoChosen = false
    /** Sources tried one after another by themselves for this title; a few, then the list is left to the viewer. */
    private var autoRetries = 0
    /** The tries began with "Devam et" (its source would not open): [MAX_RESUME_RETRIES] apply. */
    private var resumeChain = false
    /**
     * The player's opening, held on this page while LeXia tries another source by itself (TV, 14 Aralık:
     * "açar gibi yaptı, kaynak sayfasına attı, sonra başkasını açtı"): the list is never seen between tries.
     */
    private var curtain: View? = null
    /** The key that took the curtain down: its release is not passed on. */
    private var curtainKey = -1
    @Volatile private var playing: MediaStream? = null
    /** What the player is on by now, when it is not [playing] any more: chosen in there, or by LeXia's rescue, or the next episode's (28 Aralık). */
    @Volatile private var onNow: MediaStream? = null
    /** The sources of the episode the player went on to, lent to it by [rescueOptions]. */
    @Volatile private var lent: List<MediaStream> = emptyList()
    /** A source that would not open in the episode searched for next ([search] forgets the ones before): its address and why. */
    private var failedThere: Pair<String, String>? = null
    /** The next [play] is the viewer's own choice on this page (a card pressed), not LeXia's. */
    private var byHand = false
    /** The source playing now was the viewer's own choice: the player does not replace it by itself ([com.nuvio.tv.LeXiaRescue]). */
    private var playingByHand = false
    /** What the player opened last really did (see [Session]). */
    private var session: Session? = null
    private var focusedUrl = ""
    private var listShown = false
    private var auto = Auto.NO
    private val autoDeadline = Runnable { playBestNow() }
    private var nextTry: MediaStream? = null
    /** The next source after an automatic one failed; not if the viewer has started another meanwhile. */
    private val tryNext = Runnable {
        val next = nextTry
        nextTry = null
        if (next != null && playing == null && !isFinishing) {
            play(next)
            autoChosen = true
        }
    }
    /** "Devam et": the source the film or episode last played from, started again without a list. */
    private var resumeTry: MediaStream? = null
    /**
     * "Devam et" from a source played more than a few hours ago: its site (as shown, lower case) while
     * the old address is asked whether it still opens, a few seconds at most. Should the site itself
     * answer with a fresh one meanwhile, that starts. "" when not waiting: the site is not waited for
     * any longer, the most suitable source opens from the same minute (kullanıcı, 24 Aralık).
     */
    private var resumeSite = ""
    private var resumeName = ""
    /** What was watched is dubbed: "Devam et" does not start its site's subtitled copy. */
    private var resumeDubbed = false
    /**
     * The sound LeXia starts with: Türkçe dublaj, except when "Devam et" goes on with an original that was
     * watched by choice, which does not change its language half way.
     */
    private var dubFirst = true
    /** The site "Devam et" turns away from ([SourceMemory.troubled]): behind the others with the same sound. "" for none. */
    private var troubledSite = ""
    /** This search began with sources found a little while ago: the best of them need not wait. */
    private var atHand = false
    /** When this search's first source came. */
    private var firstAt = 0L

    /** What this TV can really show (4K, HDR kinds, Dolby Vision, AV1). */
    private val tv by lazy { TvAbility.of(this) }
    /** Turkish sound wanted: a dubbed source is the better first choice. */
    // What this owner chose before for films of these genres (dubbed animation, subtitled drama…), else the sound language.
    private val wantDubbed by lazy { Taste.wantsDub(this, film.genres) ?: (prefs.playAudioLang.ifBlank { Lang.device() } == "tr") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        film = try {
            Pick.from(JSONObject(intent.getStringExtra(EXTRA_FILM) ?: "{}"))
        } catch (_: Exception) {
            finish()
            return
        }
        // The age band for the player's opening card (TMDB, once per title and run).
        if (film.cert.isBlank() && film.id > 0) Thread {
            try { TmdbDiscover.cert(film.kind, film.id) } catch (_: Exception) {}
        }.start()
        imdb = film.imdbId
        sortByQuality = sourcePrefs.getBoolean("sort_quality", true)
        groupByProvider = sourcePrefs.getBoolean("group_provider", false)
        buildUi()
        updateSourceControls()
        loadCredits()
        loadContent()
        if (film.isSeries) LeXiaNuvio.nextEpisodeSoon = nextSoon
        com.nuvio.tv.LeXiaRescue.options = rescueOptions
        com.nuvio.tv.LeXiaRescue.report = rescueReport
        com.nuvio.tv.LeXiaSources.read = playerSources
        // The player readied while the sources are looked for.
        com.nuvio.tv.LeXiaWarmUp.player()
        fitSound()
    }

    /** "Gece sesi", "Diyalog netleştirme", "Filme göre ses", "Salon hissi", "TV hoparlörü modu": the player's sound path fits them and the TV's output now. */
    private fun fitSound() {
        val app = applicationContext
        val watchKey = film.key
        val own = titleLook ?: com.nuvio.tv.LeXiaTitleLook(app,
            kept = { MediaPlaybackStore(app).ownLook(watchKey) },
            keep = { sound, picture -> MediaPlaybackStore(app).saveOwnLook(watchKey, sound, picture) }
        ).also { titleLook = it }
        Perf.later("soundPath-${System.identityHashCode(this)}") {
            // First what this film or series was given of its own ("Ses tarzı", "Görüntü").
            own.open()
            val now = com.nuvio.tv.LeXiaTitleLook.mix(app)
            // "Sesi yükselt" kept for this one needs the sound worked on from its beginning.
            com.nuvio.tv.LeXiaSoundPath.fit(app, now.character || now.hall, now.speaker, MediaPlaybackStore(app).louderDb(watchKey) > 0)
        }
    }

    private var titleLook: com.nuvio.tv.LeXiaTitleLook? = null

    /**
     * The list is drawn again as add-ons answer, but not more than every [RENDER_GAP_MS] and not under
     * a moving remote: six add-ons answering one after another rebuilt every card each time, and the
     * remote stuttered on a weak TV (10 Aralık, cila). The first sources show at once.
     */
    private var lastRender = 0L
    private var lastKeyAt = 0L
    private var renderHeld = false
    private val renderLater = Runnable { renderNow() }

    private fun renderSoon(now: Boolean) {
        handler.removeCallbacks(renderLater)
        val t = android.os.SystemClock.uptimeMillis()
        val wait = maxOf(lastRender + RENDER_GAP_MS - t, lastKeyAt + KEY_CALM_MS - t)
        if (now || wait <= 0) renderNow() else handler.postDelayed(renderLater, wait)
    }

    private fun renderNow() {
        handler.removeCallbacks(renderLater)
        if (isFinishing) return
        // The player is up: drawn when it closes.
        if (playing != null) { renderHeld = true; return }
        lastRender = android.os.SystemClock.uptimeMillis()
        renderStreams()
    }

    /** This page's record of where the film stops, handed to the player. */
    private var progressRecord: LeXiaProgress? = null

    /** Sources that came while the player was up; put on the page when it closes. */
    private var heldPart: List<MediaStream>? = null

    override fun onDestroy() {
        if (LeXiaNuvio.nextEpisodeSoon === nextSoon) LeXiaNuvio.nextEpisodeSoon = null
        if (com.nuvio.tv.LeXiaRescue.options === rescueOptions) com.nuvio.tv.LeXiaRescue.options = null
        if (com.nuvio.tv.LeXiaRescue.report === rescueReport) com.nuvio.tv.LeXiaRescue.report = null
        if (com.nuvio.tv.LeXiaSources.read === playerSources) com.nuvio.tv.LeXiaSources.read = null
        // The player keeps its own copy once it starts; left here, the closed page (its pictures and
        // lists) stayed in memory until the next film.
        if (isFinishing && LeXiaPlayerActivity.progress === progressRecord) LeXiaPlayerActivity.progress = null
        titleLook?.let { own -> Perf.later("titleLook-${System.identityHashCode(this)}") { own.close() } }
        handler.removeCallbacksAndMessages(null)
        endRace()
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            lastKeyAt = android.os.SystemClock.uptimeMillis()
            DozeWatch.touched(lastKeyAt)
        }
        // Louder, quieter, silent: no choosing of sources. Neither the search nor the curtain ends by it.
        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
            event.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) return super.dispatchKeyEvent(event)
        // "Nasıldı?" is up: Geri leaves without an answer.
        if (likedScreen != null && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) finish()
            return true
        }
        // A key while the curtain is up: LeXia stops trying by itself, the list is shown (Geri too: it
        // does not leave the page under the viewer's hand).
        if (curtain != null && event.action == KeyEvent.ACTION_DOWN) {
            hideCurtain()
            handler.removeCallbacks(tryNext)
            nextTry = null
            resumeChain = false
            cancelAuto()
            curtainKey = event.keyCode
            return true
        }
        if (event.keyCode == curtainKey) {
            if (event.action == KeyEvent.ACTION_UP) curtainKey = -1
            return true
        }
        // The viewer is choosing: nothing starts by itself any more.
        if (event.action == KeyEvent.ACTION_DOWN && (resumeSite.isNotEmpty() || racing || auto != Auto.NO && searching)) cancelAuto()
        if (event.action == KeyEvent.ACTION_DOWN && nextTry != null) {
            handler.removeCallbacks(tryNext)
            nextTry = null
            updateStatus()
        }
        // Menü: Sırala, Grupla, Bitince uyu (no buttons on the page).
        if (event.keyCode == KeyEvent.KEYCODE_MENU && likedScreen == null) {
            if (event.action == KeyEvent.ACTION_UP) showOptions()
            return true
        }
        // ◀ ▶ held down stays in its row of sources (as on every LeXia page).
        if (Press.heldOutOfRow(this, event)) return true
        if (event.action == KeyEvent.ACTION_DOWN) Motion.key()
        return super.dispatchKeyEvent(event) || Press.atRowsEnd(this, event)
    }

    // ---------- Screen ----------

    private fun buildUi() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(44), dp(28), dp(44), dp(24))
            clipToPadding = false
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(TextView(this).apply {
            text = if (film.isSeries) "DİZİYİ İZLE" else "FİLMİ İZLE"
            textSize = 12f
            letterSpacing = 0.24f
            setTextColor(Color.argb(160, 255, 255, 255))
            typeface = ui.font(600)
        })
        // The name as on the film page: large, bold, in the film's own light once its picture is in.
        val titleText = TextView(this).apply {
            text = film.title
            textSize = 32f
            setTextColor(Color.WHITE)
            typeface = ui.font(800)
            letterSpacing = -0.02f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(dp(12).toFloat(), 0f, dp(2).toFloat(), Color.argb(130, 0, 0, 0))
        }
        headTitle = titleText
        // The film's logo instead of its name, when it has one that shows on a dark page.
        if (film.logo.isNotBlank()) {
            val logo = ImageView(this)
            heading.addView(logo, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
            LogoName.of(this, ui, film, titleText, logo, LogoName.Place.LINE)
        }
        heading.addView(titleText)
        // One line of facts, as on the film page: the IMDb box, then year · length · genres.
        val facts = film.details(2)
        if (film.imdb > 0 || facts.isNotBlank()) {
            val meta = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            // The yellow IMDb box (HomeLook's), sized to this page's larger words.
            if (film.imdb > 0) {
                meta.addView(TextView(this).apply {
                    text = "IMDb"
                    textSize = 11f
                    setTextColor(Color.BLACK)
                    typeface = ui.font(800)
                    setPadding(dp(6), dp(1), dp(6), dp(1))
                    background = GradientDrawable().apply { setColor(Color.parseColor("#F5C518")); cornerRadius = dp(4).toFloat() }
                })
                meta.addView(TextView(this).apply {
                    text = String.format(Locale("tr", "TR"), "%.1f", film.imdb)
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    typeface = ui.font(600)
                }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(7); rightMargin = dp(16) })
            }
            if (facts.isNotBlank()) meta.addView(TextView(this).apply {
                text = facts
                textSize = 15f
                setTextColor(Color.argb(190, 255, 255, 255))
                typeface = ui.font(500)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            heading.addView(meta, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        }
        top.addView(heading, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        // No buttons up here (TV, 9 Aralık: "sadelik istiyorum"): Sırala, Grupla, Bitince uyu are on
        // the remote's Menü key ([showOptions]); the sources are managed in Ayarlar › Medya kaynakları.
        root.addView(top)

        status = TextView(this).apply {
            text = "Kaynaklar hazırlanıyor…"
            textSize = 16f
            setTextColor(Color.argb(175, 255, 255, 255))
            typeface = ui.font(400)
            setPadding(0, dp(14), 0, dp(10))
        }
        root.addView(status)

        sourceControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(10))
            visibility = View.GONE
        }
        sortButton = action("").apply {
            setOnClickListener {
                sortByQuality = !sortByQuality
                sourcePrefs.edit().putBoolean("sort_quality", sortByQuality).apply()
                updateSourceControls()
                if (streams.isNotEmpty()) renderStreams()
            }
        }
        groupButton = action("").apply {
            setOnClickListener {
                groupByProvider = !groupByProvider
                sourcePrefs.edit().putBoolean("group_provider", groupByProvider).apply()
                updateSourceControls()
                if (streams.isNotEmpty()) renderStreams()
            }
        }
        // Only the favourite provider was asked: this asks all of them, for this page.
        allButton = action("Tüm kaynaklar").apply {
            setOnClickListener {
                skipFavorite = true
                updateSourceControls()
                rerun?.invoke()
            }
        }
        sourceControls.addView(allButton)
        // The TV sleeps when this film (or episode) ends.
        sleepButton = action("").apply {
            setOnClickListener {
                Sleep.afterPlayback = !Sleep.afterPlayback
                updateSourceControls()
                Glass.toast(this@MediaSourcePickerActivity,
                    if (Sleep.afterPlayback) "Bitince TV bir dakikalık uyarıdan sonra uykuya geçecek" else "Bitince uyku kapandı")
            }
        }
        root.addView(sourceControls)

        scroll = WholePage(this, dp(8)).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            // A chosen button grows past the list's own edge (it was cut square at the left and the foot).
            clipChildren = false
            setPadding(dp(24), 0, dp(24), 0)
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        scroll.addView(content)
        // Wider than its cards on both sides: the chosen one's rim is whole there as it grows (25 Aralık).
        root.addView(ui.clipBox(scroll), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { leftMargin = -dp(24); rightMargin = -dp(24) })
        setContentView(withBackdrop(root))
    }

    private fun updateSourceControls() {
        sortButton.text = if (sortByQuality) "Sırala: Kalite" else "Sırala: Ad"
        groupButton.text = if (groupByProvider) "Grupla: Sağlayıcı" else "Grupla: Tümü"
        allButton.visibility = if (favoriteName.isNotBlank()) View.VISIBLE else View.GONE
        sleepButton.text = if (Sleep.afterPlayback) "Bitince uyu: Açık" else "Bitince uyu: Kapalı"
    }

    private fun clearContent(showSourceControls: Boolean = false) {
        endWait()
        content.removeAllViews()
        listRows(false)
        // The row only holds "Tüm kaynaklar" now (the rest is under Seçenekler).
        sourceControls.visibility = if (showSourceControls && favoriteName.isNotBlank()) View.VISIBLE else View.GONE
    }

    /** The page holds the sources' rows: none is cut in half at its top, and there is room for that under the last one. */
    private fun listRows(on: Boolean) {
        scroll.rows = on
        content.setPadding(0, 0, 0, if (on) dp(140) else 0)
    }

    /** Sırala, Grupla, Bitince uyu: one sheet; each row switches its choice. */
    private fun showOptions() {
        val rows = listOf(
            "Sırala" to (if (sortByQuality) "Kaliteye göre" else "Ada göre"),
            "Grupla" to (if (groupByProvider) "Sağlayıcıya göre" else "Hepsi bir arada"),
            "Bitince uyu" to (if (Sleep.afterPlayback) "Açık: film bitince TV uyur" else "Kapalı")
        )
        Dialogs.list(this, "Seçenekler", rows, "OK ile değiştir", R.drawable.ic_gear) { i ->
            when (i) {
                0 -> sortButton.performClick()
                1 -> groupButton.performClick()
                2 -> sleepButton.performClick()
            }
        }
    }

    // ---------- What to show ----------

    private fun loadContent() {
        if (film.id <= 0) {
            showMessage(
                "Bu yapım tanınmadı",
                "Film kataloğunda karşılığı olmadığı için kaynak aranamıyor. Arama'dan bulup oradan açmayı dene."
            )
            return
        }
        // The add-on lists are read on a worker: the provider store's first read is a file read,
        // and on the main thread it held the page as it opened.
        val asked = generation
        worker.execute {
            val none = try {
                repository.installedAddons().isEmpty() && nuvioRepository.installedRepositories().isEmpty()
            } catch (_: Exception) { false }
            runOnUiThread {
                if (asked != generation || isFinishing || isDestroyed) return@runOnUiThread
                if (none) showNoAddons() else findContent()
            }
        }
    }

    private fun findContent() {
        // Most add-ons know a film only by its IMDb id; without it they answer nothing.
        if (imdb.isNotEmpty()) {
            if (film.isSeries) loadEpisodes() else loadMovieStreams()
            return
        }
        cancelSearch()
        val mine = generation
        status.text = "Yapım bilgisi alınıyor…"
        clearContent()
        addSkeleton()
        worker.execute {
            val found = repository.imdbId(if (film.isSeries) "tv" else "movie", film.id)
            runOnUiThread {
                if (mine != generation || isFinishing) return@runOnUiThread
                imdb = found
                if (film.isSeries) loadEpisodes() else loadMovieStreams()
            }
        }
    }

    /** Why the add-ons gave nothing, in the viewer's words. */
    private fun whyNothing(): String {
        val notes = NuvioSearch.notes
        val stremio = repository.installedAddons().count { it.enabled && "stream" in it.resources }
        val scrapers = nuvioRepository.installedScraperCount()
        val reasons = ArrayList<String>()
        if (notes.torrents.get() > 0) {
            reasons.add("${notes.torrents.get()} kaynak bulundu, ama hepsi torrent. LeXia torrent oynatmıyor.")
        }
        if (notes.unplayable.get() > 0) reasons.add("${notes.unplayable.get()} sonuç video değil, web sayfası ya da YouTube bağlantısıydı.")
        if (scrapers > 0 && notes.providers.get() == 0) {
            reasons.add("Kurulu $scrapers sağlayıcının hiçbirinde bu yapım bulunamadı.")
            // In plain Turkish: the providers' raw English lines (and the engine's name) never on screen.
            val errors = nuvioRepository.nuvioErrorsNow().map { Names.plain(it) }.filter { it.isNotBlank() }.distinct()
            if (errors.isNotEmpty()) reasons.add("Sağlayıcıların bildirdiği hata: " + errors.joinToString(", ") + ".")
        }
        if (notes.error.isNotBlank()) reasons.add(notes.error)
        if (imdb.isEmpty()) reasons.add("Bu yapımın IMDb kaydı bulunamadı; çoğu eklenti onsuz arama yapamıyor.")
        if (scrapers > 0 && BuildConfig.TMDB_API_KEY.isBlank()) reasons.add("Bu sürümde TMDB anahtarı yok; sağlayıcılar yapımı tanıyamıyor.")
        if (stremio == 0 && scrapers == 0) reasons.add("Kaynak veren bir eklenti kurulu değil.")
        return reasons.joinToString(" ").ifBlank { "Kurulu eklentiler bu yapım için oynatılabilir bir kaynak vermedi." }
    }

    private fun loadMovieStreams() {
        episodeIndex = -1
        rerun = { loadMovieStreams() }
        val anew = askAnew
        askAnew = false
        // Stremio add-ons commonly expect IMDb IDs; Nuvio turns it into the TMDB id its scrapers take.
        val stremioId = imdb.ifBlank { "tmdb:${film.id}" }
        search(
            message = "Film kaynakları aranıyor…",
            title = film.title,
            key = stremioId,
            // With a favourite provider the film starts without a list, as the viewer asked.
            auto = if (prefs.playAutoSource || favoriteId.isNotBlank()) Auto.BEST else Auto.NO,
            anew = anew,
            sources = { update -> nuvioSearch("movie", stremioId, null, null, anew = anew, update = update) },
            subtitles = { SubtitleCache.get(repository, "movie", stremioId) }
        )
    }

    private fun loadEpisodes() {
        cancelSearch()
        val mine = ++generation
        status.text = "Dizi bölümleri aranıyor…"
        clearContent()
        if (episodes.isNotEmpty()) {
            showEpisodes()
            return
        }
        addSkeleton()
        worker.execute {
            val found = try {
                repository.fetchEpisodes(film.id, imdb)
            } catch (_: Exception) {
                emptyList()
            }
            runOnUiThread {
                if (mine != generation || isFinishing) return@runOnUiThread
                episodes = found
                if (found.isNotEmpty()) WatchMarks.keepSeasons(playback, film.key, found)
                if (found.isNotEmpty() && openResumeEpisode()) return@runOnUiThread
                if (found.isEmpty()) showManualEpisodeSearch() else showEpisodes()
            }
        }
    }

    /**
     * Opened from the film page's "Devam et": goes straight to that episode's sources (once).
     * The episode is matched by its id, or by its season and number.
     */
    private fun openResumeEpisode(): Boolean {
        val target = intent.getStringExtra(EXTRA_RESUME).orEmpty()
        if (target.isBlank()) return false
        intent.removeExtra(EXTRA_RESUME)
        val numbers = EPISODE_END.find(target)?.groupValues
        val index = episodes.indexOfFirst { it.id == target }.takeIf { it >= 0 }
            ?: numbers?.let { n -> episodes.indexOfFirst { it.season == n[1].toInt() && it.episode == n[2].toInt() } }?.takeIf { it >= 0 }
            ?: numbers?.let { n -> afterSeasonEnd(n[1].toInt(), n[2].toInt()) }
            ?: -1
        if (index < 0) return false
        // The next episode is only announced (not out yet): the list, no search for a film not there.
        val chosen = episodes[index]
        if (isUnreleased(chosen) && playback.resumePositionMs(chosen.id) <= 0 && !playback.isFinished(chosen.id)) return false
        loadEpisodeStreams(index, if (prefs.playAutoSource || favoriteId.isNotBlank()) Auto.BEST else Auto.NO)
        return true
    }

    /**
     * "The episode after the last one" of a season that has no more ([season], [number] = its last
     * plus one): the next season's first, when it is out. Null otherwise.
     */
    private fun afterSeasonEnd(season: Int, number: Int): Int? {
        if (episodes.none { it.season == season && it.episode == number - 1 }) return null
        if (episodes.any { it.season == season && it.episode >= number }) return null
        val first = episodes.filter { it.season > season }.minWithOrNull(compareBy({ it.season }, { it.episode })) ?: return null
        if (isUnreleased(first)) return null
        return episodes.indexOf(first)
    }

    private fun seasonName(number: Int) = if (number > 0) "$number. Sezon" else "Özel bölümler"

    private fun episodeLine(e: MediaEpisode) =
        if (e.season > 0 && e.episode > 0) "${e.season}. Sezon  ·  ${e.episode}. Bölüm" else "Bölüm"

    /** The seasons as a row of buttons, the chosen season's episodes under it. */
    private fun showEpisodes(focusSeason: Boolean = false) {
        episodeIndex = -1
        val last = remembered("episodes")
        // Specials ("season 0") go last, as in Nuvio.
        val seasons = episodes.map { it.season }.distinct().sortedWith(compareBy({ it <= 0 }, { it }))
        if (season !in seasons) {
            season = episodes.firstOrNull { it.id == last }?.season
                ?: seasons.firstOrNull { it > 0 } ?: seasons.first()
        }
        val shown = episodes.withIndex().filter { it.value.season == season }
        val realSeasons = seasons.count { it > 0 }
        status.text = if (realSeasons > 1) "$realSeasons sezon  ·  ${episodes.count { it.season > 0 }} bölüm" else "${episodes.size} bölüm"
        clearContent()

        var focus: View? = null
        if (seasons.size > 1) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            seasons.forEach { number ->
                val chosen = number == season
                val button = action(seasonName(number), primary = chosen).apply {
                    setOnClickListener {
                        season = number
                        showEpisodes(focusSeason = true)
                    }
                }
                // Stepping through the seasons keeps the remote on the season row.
                if (chosen && focusSeason) focus = button
                row.addView(button, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) })
            }
            val strip = GlideRow(this).apply {
                isHorizontalScrollBarEnabled = false
                clipToPadding = false
                setPadding(dp(4), dp(6), dp(4), dp(6))
            }
            strip.addView(row)
            content.addView(strip, fullWidthParams(bottom = 10))
        }
        addSectionTitle(seasonName(season).uppercase(Locale.forLanguageTag("tr-TR")))
        shown.forEach { (index, episode) ->
            val card = addEpisodeCard(episode) { loadEpisodeStreams(index, if (prefs.playAutoSource) Auto.BEST else Auto.NO) }
            if (!focusSeason && (episode.id == last || focus == null)) focus = card
        }
        focusLater(focus)
        enrichSeason(season, shown.firstOrNull { it.value.id == last }?.value?.episode ?: 1)
    }

    /** Seasons whose Turkish names, summaries and stills were already asked of TMDB. */
    private val enrichedSeasons = HashSet<Int>()

    private val localSeries by lazy { EpisodeWords.isLocal(film) }

    /** The episode's name on this page; its number when it has none in Turkish. */
    private fun nameOf(e: MediaEpisode) = EpisodeWords.name(e, localSeries).ifEmpty { if (e.episode > 0) "${e.episode}. Bölüm" else "Bölüm" }

    /**
     * Fills the season with its Turkish episode names, summaries and stills ([EpisodeWords]; the add-ons' details are
     * mostly English): the shown list is drawn again where the remote was, a player already open writes them too.
     * [from]: the episode the viewer is at.
     */
    private fun enrichSeason(number: Int, from: Int) {
        if (film.id <= 0 || !enrichedSeasons.add(number)) return
        val asked = episodes
        worker.execute {
            val known = EpisodeWords.season(film, number, asked, from, repository::tmdbSeason) { soon -> runOnUiThread { turkishCame(number, soon) } }
            runOnUiThread {
                // The network may only have been away: asked again next time.
                if (known == null) enrichedSeasons.remove(number) else turkishCame(number, known)
            }
        }
    }

    private fun turkishCame(number: Int, known: List<MediaEpisode>) {
        if (isFinishing || isDestroyed) return
        val by = known.filter { it.season == number }.associateBy { it.id }
        val new = episodes.map { by[it.id] ?: it }
        if (new == episodes) return
        episodes = new
        tellPlayer()
        // The list is on the screen: drawn again with them, the remote stays where it was.
        if (season != number || by.keys.none { content.findViewWithTag<View>("episode:$it") != null }) return
        val focusTag = currentFocus?.tag as? String
        showEpisodes(focusSeason = currentFocus != null && focusTag == null)
        if (focusTag != null) content.findViewWithTag<View>(focusTag)?.let { focusLater(it) }
    }

    /** The series on the player: its Turkish words, and the pause screen's story (Turkish only, TV 30 Kasım). */
    private fun tellPlayer() {
        val at = com.nuvio.tv.LeXiaCinema.descriptionOf
        if (playingSeries.isEmpty()) return
        EpisodeWords.toPlayer(film, imdb, playingSeries, episodes)
        episodes.firstOrNull { "${it.season}:${it.episode}" == at }?.let { com.nuvio.tv.LeXiaCinema.description = EpisodeWords.story(it, localSeries) }
    }

    /** The episode handed to the player ("tt…:1:2"); empty while none was. */
    private var playingSeries = ""

    private fun releaseDay(e: MediaEpisode): String {
        val day = e.released.take(10)
        if (day.length < 10) return ""
        return try {
            val date = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(day) ?: return ""
            SimpleDateFormat("d MMMM yyyy", Locale.forLanguageTag("tr-TR")).format(date)
        } catch (_: Exception) {
            ""
        }
    }

    /** An episode with its still, name, number, air date, length and summary. */
    private fun addEpisodeCard(episode: MediaEpisode, onClick: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(20), dp(14))
            background = panelBackground()
            isFocusable = true
            isClickable = true
            tag = "episode:${episode.id}"
            alpha = if (isUnreleased(episode)) 0.6f else 1f
            // Not out yet: no source can be found, so say when it comes instead of searching.
            setOnClickListener {
                if (isUnreleased(episode)) {
                    val day = releaseDay(episode)
                    Glass.toast(this@MediaSourcePickerActivity,
                        if (day.isNotBlank()) "Bu bölüm $day tarihinde yayınlanacak" else "Bu bölüm henüz yayınlanmadı")
                } else onClick()
            }
        }
        // Apple TV's episode row: a wide still with its progress on it, the number over the name.
        val frame = android.widget.FrameLayout(this).apply {
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(12).toFloat())
                }
            }
            setBackgroundColor(Color.argb(40, 255, 255, 255))
        }
        val still = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(still, android.widget.FrameLayout.LayoutParams(-1, -1))
        card.addView(frame, LinearLayout.LayoutParams(dp(256), dp(144)).apply { rightMargin = dp(22) })
        // No still yet (a series just out): the series' own picture dimmed, or a title card ([EpisodeStill]).
        EpisodeStill.fill(this, ui, frame, still, dp(256), episode.episode, episode.thumbnail, film.backdrop, film.poster, filmAccent, dp(12).toFloat()) { SpareStills.of(episode, it) }
        val progress = playback.progress(episode.id)
        val finished = progress == null && playback.isFinished(episode.id)
        // A soft shade at the bottom of the still, for the bar on it.
        if (progress != null || finished) frame.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(Color.argb(170, 0, 0, 0), Color.TRANSPARENT))
        }, android.widget.FrameLayout.LayoutParams(-1, dp(48), Gravity.BOTTOM))
        // How much of it was watched, on the still itself.
        if (progress != null) {
            val track = android.widget.FrameLayout(this).apply {
                background = GradientDrawable().apply { cornerRadius = dp(2).toFloat(); setColor(Color.argb(90, 255, 255, 255)) }
            }
            val fill = View(this).apply {
                background = GradientDrawable().apply { cornerRadius = dp(2).toFloat(); setColor(Color.WHITE) }
            }
            track.addView(fill, android.widget.FrameLayout.LayoutParams(0, -1))
            track.post {
                fill.layoutParams = fill.layoutParams.apply { width = (track.width * progress.coerceAtLeast(0.03f)).toInt() }
            }
            frame.addView(track, android.widget.FrameLayout.LayoutParams(-1, dp(4), Gravity.BOTTOM).apply { setMargins(dp(12), 0, dp(12), dp(10)) })
        }
        // Watched: a small tick in the corner.
        if (finished) {
            still.alpha = 0.6f
            frame.addView(TextView(this).apply {
                text = "✓"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(C.INK)
                typeface = ui.font(800)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
            }, android.widget.FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(8), dp(8), 0) })
        }
        // Chosen: a play button rises in the middle of the still.
        val play = android.widget.FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(215, 255, 255, 255)) }
            alpha = 0f
            scaleX = 0.8f
            scaleY = 0.8f
        }
        play.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_play)
            setColorFilter(C.INK, android.graphics.PorterDuff.Mode.SRC_IN)
            setPadding(dp(13), dp(12), dp(11), dp(12))
        }, android.widget.FrameLayout.LayoutParams(-1, -1))
        if (!isUnreleased(episode)) frame.addView(play, android.widget.FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))

        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (episode.episode > 0) texts.addView(TextView(this).apply {
            text = "${episode.episode}. BÖLÜM"
            textSize = 12f
            letterSpacing = 0.2f
            setTextColor(hue())
            typeface = ui.font(800)
            setPadding(0, 0, 0, dp(4))
        })
        texts.addView(TextView(this).apply {
            text = nameOf(episode)
            textSize = 21f
            setTextColor(Color.WHITE)
            typeface = ui.font(700)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val facts = listOfNotNull(
            "✓ İzlendi".takeIf { finished },
            progress?.let { "Yarıda kaldı" },
            releaseDay(episode).takeIf { it.isNotBlank() },
            episode.runtime.takeIf { it > 0 }?.let { "$it dk" },
            "Henüz yayınlanmadı".takeIf { isUnreleased(episode) }
        )
        if (facts.isNotEmpty()) texts.addView(TextView(this).apply {
            text = facts.joinToString("  ·  ")
            textSize = 13f
            setTextColor(Color.argb(170, 255, 255, 255))
            typeface = ui.font(600)
            setPadding(0, dp(5), 0, 0)
        })
        val story = EpisodeWords.story(episode, localSeries)
        if (story.isNotEmpty()) texts.addView(TextView(this).apply {
            text = story
            textSize = 14f
            setTextColor(Color.argb(150, 255, 255, 255))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(0f, 1.15f)
            setPadding(0, dp(8), 0, 0)
        })
        card.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.setOnFocusChangeListener { view, focused ->
            view.background = if (focused) focusedBackground() else panelBackground()
            ink(view, focused)
            grow(view, focused, 1.015f)
            Motion.to(play, Motion.SHOW, if (focused) 1f else 0f)
            Motion.to(play, Motion.GROW, if (focused) 1f else 0.8f)
        }
        content.addView(card, fullWidthParams(bottom = 10))
        return card
    }

    /** "TBA", "TBD", "Episode 3": a name not given yet. */
    private fun isUnreleased(e: MediaEpisode): Boolean = !WatchMarks.aired(e)

    private fun showManualEpisodeSearch() {
        status.text = "Eklentiler bölüm listesi vermedi."
        clearContent()
        addMessageCard(
            "Sezon ve bölüm numarasıyla ara",
            "Bazı dizi eklentileri bölüm listesi vermez; kaynakları sezon ve bölüm numarasıyla bulur."
        )
        val button = action("Bölüm numarası gir", primary = true).apply {
            setOnClickListener { showEpisodeNumberDialog() }
        }
        content.addView(button, fullWidthParams(top = 14))
        focusLater(button)
    }

    private fun showEpisodeNumberDialog() {
        var seasonField: EditText? = null
        var episodeField: EditText? = null
        Dialogs.form(
            this, "Bölüm seç", "Sezon ve bölüm numarasını gir; kaynaklar o bölüm için aranır.", "Kaynakları ara",
            build = { u, content ->
                val sf = Dialogs.field(this, u, (typedSeason.takeIf { it > 0 } ?: 1).toString(), "Sezon", numeric = true)
                val ef = Dialogs.field(this, u, (typedEpisode.takeIf { it > 0 } ?: 1).toString(), "Bölüm", numeric = true)
                content.addView(u.label("SEZON", C.TEXT3))
                content.addView(sf, LinearLayout.LayoutParams(-1, -2).apply { topMargin = u.u(10) })
                content.addView(u.label("BÖLÜM", C.TEXT3), LinearLayout.LayoutParams(-2, -2).apply { topMargin = u.u(22) })
                content.addView(ef, LinearLayout.LayoutParams(-1, -2).apply { topMargin = u.u(10) })
                seasonField = sf
                episodeField = ef
                sf
            },
            ok = {
                val s = seasonField?.text?.toString()?.toIntOrNull()
                val e = episodeField?.text?.toString()?.toIntOrNull()
                if (s == null || e == null || s !in 1..100 || e !in 1..2000) {
                    Glass.toast(this, "Geçerli bir sezon ve bölüm numarası gir")
                    false
                } else {
                    loadTypedEpisode(s, e, if (prefs.playAutoSource) Auto.BEST else Auto.NO)
                    true
                }
            }
        )
    }

    private fun loadEpisodeStreams(index: Int, auto: Auto) {
        val episode = episodes.getOrNull(index) ?: return
        episodeIndex = index
        season = episode.season
        remember("episodes", episode.id)
        searchEpisode(episode.id, nameOf(episode), episode.season, episode.episode, auto)
        // Its Turkish name and story are ready by the time the film starts.
        enrichSeason(episode.season, episode.episode)
    }

    private fun loadTypedEpisode(s: Int, e: Int, auto: Auto) {
        episodeIndex = -1
        typedSeason = s
        typedEpisode = e
        searchEpisode("${imdb.ifBlank { "tmdb:${film.id}" }}:$s:$e", "$s. Sezon · $e. Bölüm", s, e, auto)
    }

    private fun searchEpisode(videoId: String, title: String, s: Int, e: Int, auto: Auto) {
        rerun = { searchEpisode(videoId, title, s, e, Auto.NO) }
        val anew = askAnew
        askAnew = false
        search(
            message = "Kaynaklar aranıyor  ·  $title",
            title = "${film.title} · $title",
            key = videoId,
            auto = if (auto == Auto.NO && favoriteId.isNotBlank()) Auto.BEST else auto,
            anew = anew,
            sources = { update ->
                nuvioSearch("series", videoId, s.takeIf { it > 0 && e > 0 }, e.takeIf { s > 0 && it > 0 }, anew = anew, update = update)
            },
            subtitles = { SubtitleCache.get(repository, "series", videoId) }
        )
    }

    /**
     * NuvioTV's own search (Stremio add-ons and plugin repositories together), shown in this list.
     * LeXia's Stremio add-ons are handed to Nuvio's store first; runs on a worker thread.
     */
    private fun nuvioSearch(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        favourite: String = favoriteId,
        quiet: Boolean = false,
        anew: Boolean = false,
        update: (List<MediaStream>) -> Unit
    ): List<MediaStream> {
        val app = applicationContext
        if (imdb.isNotBlank()) {
            // LeXia already knows both ids: Nuvio need not ask TMDB for the pair.
            LeXiaNuvio.tmdbService.preCacheMapping(imdb, film.id, if (film.isSeries) "tv" else "movie")
        }
        try {
            runBlocking { LeXiaNuvio.setStremioAddons(app, repository.installedAddons().filter { it.enabled }.map { it.baseUrl }) }
        } catch (e: Exception) {
            Log.w("LeXiaSources", "Add-ons not handed to Nuvio: ${e.message}")
        }
        return NuvioSearch.streams(app, type, videoId, season, episode, favourite, quiet, anew, onUpdate = update)
    }

    /**
     * The player is in an episode's last minutes: the next one's sources are looked for now (the
     * same search the source page makes, so it joins it) and kept, so it starts at once.
     */
    private val nextSoon: (Int, Int) -> Unit = { s, e ->
        runOnUiThread {
            // Not out yet (a weekly series' next episode): nothing to look for.
            if (!isFinishing && !isDestroyed && s > 0 && e > 0 && episodes.none { it.season == s && it.episode == e && isUnreleased(it) }) {
                // Its own length, for "00:50'de biter" on the next-episode card.
                com.nuvio.tv.LeXiaCinema.nextMinutes = episodes.firstOrNull { it.season == s && it.episode == e }?.runtime ?: 0
                com.nuvio.tv.LeXiaCinema.nextOf = "$s:$e"
                val videoId = episodes.firstOrNull { it.season == s && it.episode == e }?.id
                    ?: "${imdb.ifBlank { "tmdb:${film.id}" }}:$s:$e"
                val app = applicationContext
                val fav = favoriteId
                Thread {
                    try {
                        if (SourceMemory(app).kept(videoId).isNotEmpty()) return@Thread
                        val found = nuvioSearch("series", videoId, s, e, fav, quiet = true) { }
                        if (found.isNotEmpty()) SourceMemory(app).keep(videoId, found)
                    } catch (ex: Exception) {
                        Log.w("LeXiaSources", "Next episode not looked up: ${ex.message}")
                    }
                }.start()
            }
        }
    }

    /** The episode after the one on screen, as (what to show, how to load it); null at the end. */
    private fun nextEpisode(): Pair<String, (Auto) -> Unit>? {
        if (!film.isSeries) return null
        if (episodeIndex >= 0) {
            val next = episodes.getOrNull(episodeIndex + 1) ?: return null
            if (next.season <= 0 || isUnreleased(next)) return null
            val index = episodeIndex + 1
            val name = episodeLine(next) + EpisodeWords.name(next, localSeries).let { if (it.isEmpty()) "" else "  ·  $it" }
            return name to { auto: Auto -> loadEpisodeStreams(index, auto) }
        }
        if (typedSeason > 0 && typedEpisode > 0) {
            val s = typedSeason
            val e = typedEpisode + 1
            return "$s. Sezon  ·  $e. Bölüm" to { auto: Auto -> loadTypedEpisode(s, e, auto) }
        }
        return null
    }

    // ---------- Searching ----------

    private fun cancelSearch() {
        // Answers still on their way belong to a search nobody is waiting for.
        generation++
        endRace()
        handler.removeCallbacks(autoDeadline)
        handler.removeCallbacks(startLater)
        handler.removeCallbacks(tryNext)
        nextTry = null
        running.forEach { it.cancel(true) }
        running.clear()
        searching = false
        auto = Auto.NO
        resumeSite = ""
    }

    private fun cancelAuto() {
        handler.removeCallbacks(autoDeadline)
        // A race of two sources still running starts nothing now: a key meant "I choose" (it used to
        // start the film a moment later all the same).
        endRace()
        // "Devam et" asking its last source: the viewer chose to look, so it no longer starts by itself.
        val held = resumeSite.isNotEmpty() && !searching
        resumeSite = ""
        auto = Auto.NO
        if (held) settled() else updateStatus()
    }

    /**
     * Asks both kinds of add-ons at the same time and fills the list as answers come in, so one
     * slow add-on (a scraper may take two minutes) holds nothing up.
     */
    private fun search(
        message: String,
        title: String,
        key: String,
        auto: Auto,
        anew: Boolean,
        sources: ((List<MediaStream>) -> Unit) -> List<MediaStream>,
        subtitles: () -> List<MediaSubtitle>
    ) {
        cancelSearch()
        val mine = ++generation
        searchAt = android.os.SystemClock.uptimeMillis()
        searchFrom = searchAt
        streams = emptyList()
        oldAddresses.clear()
        starved = false
        lowHidden.clear()
        waitedForDub = false
        wrongHidden.clear()
        addonSubtitles = emptyList()
        // Looked for again because they would not open: the very same addresses are not tried again by themselves.
        if (!anew) { failed.clear(); lastFailure = "" }
        failedThere?.let { (url, why) -> failed[url] = why; lastFailure = why }
        failedThere = null
        lastFailedFile = null
        againWhy = ""
        autoRetries = 0
        resumeChain = false
        focusedUrl = ""
        listShown = false
        playbackTitle = title
        mediaKey = key
        this.auto = auto
        searching = true
        status.text = message
        clearContent()

        // Left half way: it goes on where it stopped, from the source it played on, with no list and
        // no waiting. Should that source no longer open, or have kept stopping, the search below finds
        // the most suitable one by itself.
        resumeTry = null
        // The kept sources and the last source are files: read away from the screen (a long list
        // of kept sources held the page's opening on a weak TV), then the search goes on here.
        addSkeleton()
        val dead = failed.keys.toSet()
        running.add(worker.submit {
            val last = (try { if (playback.resumePositionMs(key) > 0) memory.lastPlayed(key) else null } catch (_: Exception) { null })?.takeIf { it.url !in dead }
            // It gave trouble, or the owner has put its site away since ("Bu siteyi önerme").
            val troubled = last != null && try {
                memory.troubled(key, sourceName(last)) || siteKey(last) in sitesOff()
            } catch (_: Exception) { false }
            // Only an address from the last few hours surely still plays; an older one is asked first.
            val resumeFrom = last?.takeIf { !troubled && memory.lastPlayed(key, SourceMemory.FRESH_MS) != null }
            val kept = try { memory.kept(key) } catch (_: Exception) { emptyList() }
            runOnUiThread {
                if (mine == generation && !isFinishing) searchOn(mine, key, last, resumeFrom, troubled, kept, sources, subtitles)
            }
        })
    }

    /** The rest of [search], once its files were read. */
    private fun searchOn(
        mine: Int,
        key: String,
        last: MediaStream?,
        resumeFrom: MediaStream?,
        troubled: Boolean,
        kept: List<MediaStream>,
        sources: ((List<MediaStream>) -> Unit) -> List<MediaStream>,
        subtitles: () -> List<MediaSubtitle>
    ) {
        val lastSite = last?.let { siteOf(it) }.orEmpty()
        resumeSite = if (resumeFrom == null && !troubled) lastSite else ""
        troubledSite = if (troubled) lastSite else ""
        resumeName = last?.name.orEmpty()
        resumeDubbed = last?.tags?.turkish == "Dublaj"
        dubFirst = last == null || resumeDubbed || wantDubbed && remembered("choices").substringAfterLast('|') != "Altyazılı"
        atHand = kept.isNotEmpty()
        if (last != null) {
            // "Devam et" is no choosing of sources, whatever the setting; more than one is tried.
            if (this.auto == Auto.NO) this.auto = Auto.BEST
            resumeChain = true
            if (troubled) status.text = "Kaldığın yerden açılacak  ·  En uygun kaynak seçiliyor…"
            else if (resumeFrom == null) status.text = "Kaldığın yerden açılacak  ·  ${sourceName(last)} deneniyor…"
        }
        // Sources found for this a little while ago: on the page (and the best one started) at
        // once; the fresh search below adds what is new.
        if (kept.isNotEmpty()) {
            oldAddresses.addAll(kept.map { it.url })
            // The last source starts by itself below: none of these does (28 Aralık: two players were opened).
            addStreams(kept, start = resumeFrom == null)
            if (resumeSite.isEmpty() && this.auto != Auto.NO && resumeFrom == null) playBestNow()
        }

        // No film on screen: the providers' search is never left waiting. The player pauses it while a
        // film plays and lets it go when it closes; should that "go on" be lost (a player closed in an
        // odd way), only the add-ons answered and the providers waited for ever ("aranıyor…", 15 Aralık).
        if (playing == null) com.nuvio.tv.LeXiaNuvio.pauseSearches(this, false)

        var open = 2
        fun partial(part: List<MediaStream>) = runOnUiThread {
            if (mine == generation && !isFinishing) {
                // The player is up: late answers wait here; redrawing the hidden page made the film stutter.
                if (playing != null) { heldPart = part; return@runOnUiThread }
                renewed(part)
                addStreams(part)
                smartStart()
            }
        }
        fun finished() = runOnUiThread {
            if (mine != generation || isFinishing) return@runOnUiThread
            open--
            if (open == 0) searchDone()
        }
        // A broken subtitle add-on must not hide the sources.
        running.add(worker.submit {
            try {
                val found = subtitles()
                runOnUiThread { if (mine == generation && !isFinishing) addonSubtitles = found }
            } catch (e: Exception) {
                Log.w("LeXiaSources", "Subtitle search failed: ${e.message}")
            } finally {
                finished()
            }
        })
        running.add(worker.submit {
            try {
                partial(sources(::partial))
            } catch (e: Exception) {
                Log.w("LeXiaSources", "Source search failed: ${e.message}")
            } finally {
                finished()
            }
        })
        if (resumeFrom != null) {
            status.text = "Kaldığın yerden açılıyor  ·  ${sourceName(resumeFrom)}"
            resumeTry = resumeFrom
            play(resumeFrom)
        } else if (last != null && resumeSite.isNotEmpty()) {
            // Older than a few hours: many addresses still open the next day (a file, not a page).
            // Asked once, quietly, while the search runs; if it still gives video it starts at once.
            val old: MediaStream = last
            val probe = probe(old, OLD_SOURCE_MS)
            worker.submit {
                val ok = probe.answers()
                runOnUiThread {
                    // Its site's fresh address, or the viewer's key, came first.
                    if (mine != generation || isFinishing || resumeSite.isEmpty() || playing != null) return@runOnUiThread
                    if (!ok) { resumeElsewhere(); return@runOnUiThread }
                    status.text = "Kaldığın yerden açılıyor  ·  ${sourceName(old)}"
                    resumeTry = old
                    play(old)
                    if (!searching) settled()
                }
            }
        }
    }

    /**
     * "Devam et": the last source no longer opens, and its site is not waited for (kullanıcı, 24 Aralık);
     * the most suitable one opens from the same minute. At once when sources were at hand or the search is
     * over, else after the usual few seconds of answers, counted from the first.
     */
    private fun resumeElsewhere() {
        resumeSite = ""
        if (!searching) { settled(); return }
        if (streams.isEmpty()) {
            status.text = "Son kaynak açılmıyor  ·  En uygun kaynak aranıyor…"
            return
        }
        updateStatus()
        if (atHand || startsNow(streams)) { playBestNow(); return }
        smartStart()
        if (auto == Auto.NO) return
        handler.removeCallbacks(autoDeadline)
        handler.postDelayed(autoDeadline, (firstAt + AUTO_WAIT_MS - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L))
    }

    /**
     * While the sources are looked for: the page's shape, softly shining (the Önerilen card and two
     * rows of cards), instead of an empty page with one line of text. The first sources replace it.
     */
    private fun addSkeleton() {
        waitFrom = android.os.SystemClock.uptimeMillis()
        handler.removeCallbacks(waitBeat)
        handler.postDelayed(waitBeat, WAIT_BEAT_MS)
        // Nothing to choose yet, nothing to read: ▼ leaves the page in its place.
        scroll.rows = true
        val glow = Color.argb(34, 255, 255, 255)
        val hero = View(this).apply { background = Fx.Shimmer(glow, dp(22).toFloat(), lasting = true) }
        content.addView(hero, LinearLayout.LayoutParams(-1, dp(104)).apply { topMargin = dp(4); bottomMargin = dp(26) })
        val label = View(this).apply { background = Fx.Shimmer(glow, dp(4).toFloat(), lasting = true) }
        content.addView(label, LinearLayout.LayoutParams(dp(180), dp(12)).apply { bottomMargin = dp(16) })
        repeat(2) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until GRID_COLUMNS) {
                val tile = View(this).apply { background = Fx.Shimmer(glow, dp(18).toFloat(), lasting = true); alpha = 1f - it * 0.35f }
                row.addView(tile, LinearLayout.LayoutParams(0, dp(96), 1f).apply { if (i > 0) leftMargin = dp(12) })
            }
            content.addView(row, fullWidthParams(bottom = 16))
        }
    }

    /**
     * Nothing to show yet: the line says every second how long it has been looked for, and after a while that
     * nothing came so far (kullanıcı, 27 Aralık: "ekran donmuş gibi görünüyor"; the line never changed).
     */
    private var waitFrom = 0L
    private var waitSaid = ""
    private var waitWords = ""
    private val waitBeat = object : Runnable {
        override fun run() {
            if (waitFrom == 0L || isFinishing) return
            // Said anew by the search meanwhile: that is what is counted on.
            if (status.text.toString() != waitSaid) waitWords = status.text.toString()
            val seconds = (android.os.SystemClock.uptimeMillis() - waitFrom) / 1000
            if (seconds >= 3 && waitWords.isNotBlank()) {
                val words = when {
                    // The episode list, the title's own details: only counted.
                    "aranıyor" !in waitWords || "aynak" !in waitWords || seconds < 20 -> waitWords.removeSuffix("…")
                    seconds < 45 -> "Henüz kaynak çıkmadı, arama sürüyor"
                    else -> "Bu yapım zor bulunuyor, arama sürüyor"
                }
                waitSaid = "$words  ·  $seconds sn"
                status.text = waitSaid
            }
            handler.postDelayed(this, WAIT_BEAT_MS)
        }
    }

    private fun endWait() {
        waitFrom = 0L
        handler.removeCallbacks(waitBeat)
    }

    /** Behind the player or another page nothing is counted. */
    override fun onPause() {
        handler.removeCallbacks(waitBeat)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (waitFrom == 0L) return
        handler.removeCallbacks(waitBeat)
        handler.post(waitBeat)
    }

    /** When the search on the page began ([stillExpected]). */
    private var searchFrom = 0L

    /** When the search on the page began (Açılış süreleri: until its first source). */
    private var searchAt = 0L

    /** Addresses kept from an earlier search that this one has not found (yet). */
    private val oldAddresses = HashSet<String>()

    /** The same source of a site, whatever its address is now. */
    private fun sameSource(s: MediaStream) = "${s.addonName.trim().lowercase()}|${s.name}|${s.tags.resolution}"

    /** [part] answers the search: what it found again is no longer old, and a new address takes the old one's place. */
    private fun renewed(part: List<MediaStream>) {
        if (oldAddresses.isEmpty()) return
        part.forEach { oldAddresses.remove(it.url) }
        val here = part.mapTo(HashSet()) { sameSource(it) }
        val gone = streams.filter { it.url in oldAddresses && sameSource(it) in here }
        if (gone.isEmpty()) return
        gone.forEach { oldAddresses.remove(it.url) }
        streams = streams - gone.toSet()
        // The remote stays on that source.
        gone.firstOrNull { it.url == focusedUrl }?.let { was -> focusedUrl = part.first { sameSource(it) == sameSource(was) }.url }
    }

    /** [start]: one of them may start by itself. */
    private fun addStreams(part: List<MediaStream>, start: Boolean = true) {
        val known = streams.mapTo(HashSet()) { "${it.addonName.lowercase()}|${it.url}" }
        val new = part.filter { known.add("${it.addonName.lowercase()}|${it.url}") }
        // Below the lowest picture wanted (Ayarlar › Oynatma ve Takip): left out, only counted.
        val min = prefs.playMinRes
        val kept = new.filter { !it.tags.belowMin(min) }
        lowHidden.addAll(new.filter { it.tags.belowMin(min) }.map { it.url })
        // Yanlış dosya kalkanı: a file named as another episode or film stays off (kept aside, counted).
        val wrong = kept.filter { WrongFile.isWrong(WrongFile.nameOf(it), mediaKey, film.title, film.year) }
        wrongHidden.addAll(wrong)
        // "Bu siteyi önerme": the owner's left-out sites never come.
        val sitesOff = sitesOff()
        val off = if (sitesOff.isEmpty()) emptyList() else (kept - wrong.toSet()).filter { siteKey(it) in sitesOff }
        val fresh = kept - wrong.toSet() - off.toSet()
        if (fresh.isEmpty()) return
        val first = streams.isEmpty()
        if (first) firstAt = android.os.SystemClock.uptimeMillis()
        // The home screen marks this title as playable.
        if (first) playback.markAvailable(film.key)
        if (first && searchAt > 0) {
            Timings.add(this, Timings.SOURCES, android.os.SystemClock.uptimeMillis() - searchAt)
            searchAt = 0L
        }
        streams = streams + fresh
        renderSoon(first)
        // The site of the source most likely to play is reached now: the player takes that connection.
        best()?.let { com.nuvio.tv.LeXiaWarmUp.site(it.url, it.headers) }
        if (!start) return
        // "Devam et" asking its last source: its site's fresh address starts it too; nothing else does meanwhile.
        if (resumeSite.isNotEmpty()) {
            if (searching) playResumeSite()
            return
        }
        if (auto != Auto.NO && searching && startsNow(fresh)) {
            playBestNow()
            return
        }
        if ((first || starved) && auto != Auto.NO && searching) {
            // Waited for long enough already.
            val now = starved && fresh.any { it.url !in failed && rightSound(it) }
            starved = false
            if (now) { playBestNow(); return }
            handler.removeCallbacks(autoDeadline)
            handler.postDelayed(autoDeadline, AUTO_WAIT_MS)
        }
    }

    /** One of [list] is reason enough to start the best source now, instead of waiting for more answers. */
    private fun startsNow(list: List<MediaStream>): Boolean {
        // The favourite provider answered: nothing else is waited for.
        if (list.any { isFavorite(it) }) return true
        // A site that opens quickly here and has always played well, in Full HD or better, that this TV
        // shows well: started now instead of waiting for the slower add-ons (the film starts sooner).
        // Only a Turkish dubbed copy starts this early (TV, 1 Aralık: an original started before the
        // dubbed ones had answered); otherwise the search goes on and the dubbed one is chosen.
        return favoriteName.isBlank() && list.any { st ->
            val site = sourceName(st)
            rightSound(st) && !gaveTrouble(st) &&
                memory.fast(site) && memory.proven(site) && st.tags.tier(tv) > 0 && !st.tags.belowMin(1080) &&
                st.tags.troubleOn(tv).isEmpty() && !st.tags.cinemaCopy
        }
    }

    private fun searchDone() {
        searching = false
        running.clear()
        // "Devam et" is still asking its last source: the answer, within seconds, says what opens.
        if (resumeSite.isNotEmpty()) updateStatus() else settled()
    }

    /** The search is over and nothing is waited for: the best source opens, or the list, or why there is none. */
    private fun settled() {
        // Only files that looked like another one came: shown after all (the name may lie), never started alone.
        if (streams.isEmpty() && wrongHidden.isNotEmpty()) {
            auto = Auto.NO
            streams = wrongHidden.toList()
            wrongHidden.clear()
            renderStreams()
        }
        if (streams.isEmpty()) {
            auto = Auto.NO
            hideCurtain()
            if (lowHidden.isNotEmpty()) showMessage(
                "Yalnızca düşük kaliteli kaynak bulundu",
                "${lowHidden.size} kaynak ${prefs.playMinRes}p'nin altındaydı, gösterilmedi. " +
                    "İstersen Ayarlar › Oynatma › En düşük kalite'den değiştirebilirsin."
            ) else {
                // Why nothing came is worked out on a worker: it reads the providers' store and this
                // app's log, which held the screen for up to a second on the TV.
                val heading = if (film.isSeries) "Bu bölüm için kaynak bulunamadı" else "Oynatılabilir kaynak bulunamadı"
                val asked = generation
                worker.execute {
                    val why = try { whyNothing() } catch (_: Exception) { "Kurulu eklentiler bu yapım için oynatılabilir bir kaynak vermedi." }
                    runOnUiThread {
                        // (One may have come meanwhile: the list stands there.)
                        if (asked != generation || isFinishing || isDestroyed || streams.isNotEmpty()) return@runOnUiThread
                        showMessage(heading, why)
                        if (film.isSeries) addBackToEpisodes()
                    }
                }
                return
            }
            if (film.isSeries) addBackToEpisodes()
            return
        }
        updateStatus()
        val found = streams
        val key = mediaKey
        val old = HashSet(oldAddresses)
        worker.submit { memory.keep(key, found, old) }
        val why = againWhy
        againWhy = ""
        // The search ended with nothing but what would not open.
        if (why.isNotEmpty() && playing == null && researchedFor != mediaKey && found.all { it.url in failed }) { lookAgain(why); return }
        if (auto != Auto.NO) playBestNow()
    }

    /** Every source is asked again, once per film: fresh addresses in place of the ones that went stale. */
    private fun lookAgain(why: String) {
        researchedFor = mediaKey
        val again = rerun ?: return
        askAnew = true
        again()
        status.text = "$why  ·  Kaynaklar yeniden aranıyor…"
    }

    private fun updateStatus() {
        if (streams.isEmpty()) return
        val count = "${streams.size} kaynak"
        status.text = when {
            resumeSite.isNotEmpty() -> "$count bulundu  ·  Kaldığın yerden açılacak, son kaynak deneniyor…"
            auto != Auto.NO -> "$count bulundu  ·  En uygun kaynak açılıyor…"
            searching -> "$count bulundu  ·  Diğer eklentiler aranıyor…"
            failed.isNotEmpty() -> "${lastFailure.ifBlank { "Kaynak açılmadı" }}  ·  Başka bir kaynak seç."
            // The count is in the list's title: the line only says what to do.
            else -> "Bir kaynak seç"
        }
    }

    // ---------- Choosing ----------

    private fun signature(stream: MediaStream) =
        listOf(stream.addonName.trim().lowercase(), stream.tags.resolution.toString(), stream.tags.turkish).joinToString("|")

    /** 2: same add-on, resolution and dubbing as the remembered choice; 1: same add-on; 0: neither. */
    private fun likeness(stream: MediaStream, wanted: String): Int = when {
        wanted.isBlank() -> 0
        signature(stream) == wanted -> 2
        stream.addonName.trim().lowercase() == wanted.substringBefore('|') -> 1
        else -> 0
    }

    private val memory by lazy { SourceMemory(this) }
    /** Sites whose source would not open on this page: the next try by itself is from another site. */
    private val failedSites = HashSet<String>()
    /** The source the list marks "Senin için en iyi kaynak" (set while the list is drawn). */
    private var bestUrl: String? = null
    /** A film was watched to the end in the player just closed: "Beğendin mi?" is asked. */
    @Volatile private var justFinished = false
    /** "Beğenmedim, bırak": the place the player still keeps as it goes must not bring the film back. */
    @Volatile private var letGo = false

    private fun score(stream: MediaStream) = stream.tags.score(tv, wantDubbed)

    /**
     * The source to start without asking: what the viewer picked for this title last time (so a
     * series stays on one source), otherwise the best picture this TV can show.
     */
    private fun best(): MediaStream? = ranked().firstOrNull()

    /** The sources in the order LeXia would start them by itself ([best] first). */
    private fun ranked(): List<MediaStream> = ranked(streams.filter { it.url !in failed })

    /** [wanted]: the source to stay near ([signature]). */
    private fun ranked(pool: List<MediaStream>, wanted: String = remembered("choices")): List<MediaStream> {
        val favorite = pool.filter { isFavorite(it) }
        return (if (favoriteName.isNotBlank()) favorite else pool)
            .withIndex()
            .sortedWith(
                // What this TV cannot show well (or a cinema copy) never comes first.
                compareByDescending<IndexedValue<MediaStream>> { it.value.tags.tier(tv) > 0 }
                    // Sessiz yedek: the same file (its size to the byte) from another add-on, after it
                    // failed from one; the address differs, the film, sound and picture do not.
                    .thenByDescending { twinOfFailed(it.value) }
                    // A site that just would not open here goes behind the others (another link of it
                    // usually fails the same way); it is still tried when nothing else is left.
                    .thenBy { sourceName(it.value).trim().lowercase() in failedSites }
                    // Türkçe dublaj first, before any site record or the last choice (TV, 10 Aralık: "TR dublaj öncelik ilk").
                    .thenByDescending { rightSound(it.value) }
                    // Another language's dub after the original (and what does not tell).
                    .thenBy { it.value.tags.otherDub }
                    // So does one that keeps failing here (marked at the end of the list too): a
                    // "1080p" label must not spend a try on a site that has stopped opening.
                    .thenBy { memory.unreliable(sourceName(it.value)) }
                    // "Devam et": not the site it stalled on last time, when another has the same sound.
                    .thenBy { gaveTrouble(it.value) }
                    // A site sitting out a time out (it failed twice in a row lately), then one that
                    // keeps stopping while the others play: after the rest, still tried when nothing else is left.
                    .thenBy { memory.penalized(sourceName(it.value)) }
                    .thenBy { memory.shaky(sourceName(it.value)) }
                    .thenByDescending { likeness(it.value, wanted) }
                    // The picture class first: a site's record never lifts a poor picture over a good one.
                    .thenByDescending { honestTier(it.value) }
                    // Within it, sites that played before come before ones that would not open,
                    // A site that does well (or badly) with this kind of title, films or series, on this TV.
                    .thenByDescending { memory.kindFit(sourceName(it.value), kindName) }
                    .thenByDescending { memory.trust(sourceName(it.value)) }
                    // then the ones that play without stopping, the ones that played lately, then
                    // the ones that start within a few seconds.
                    .thenByDescending { memory.steady(sourceName(it.value)) }
                    .thenByDescending { memory.playedLately(sourceName(it.value)) }
                    .thenByDescending { memory.fast(sourceName(it.value)) }
                    .thenByDescending { score(it.value) }
                    .thenBy { it.index }
            )
            .map { it.value }
            .let { order ->
                // A 4K copy too heavy for the line waits behind a light one that is as good a choice.
                LineFit.lightFirst(
                    order,
                    heavy = { heavy(it) },
                    stands = { s ->
                        val site = sourceName(s)
                        honestTier(s) >= 3 && site.trim().lowercase() !in failedSites && !gaveTrouble(s) &&
                            !memory.unreliable(site) && !memory.penalized(site) && !memory.shaky(site)
                    },
                    dubbed = { rightSound(it) },
                    fourK = { it.tags.resolution >= 2160 }
                )
            }
    }

    /** The film's (or the chosen episode's) length in minutes; 0 when not known. */
    private val runtimeMinutes: Int get() = if (film.isSeries) episodes.getOrNull(episodeIndex)?.runtime ?: 0 else film.runtime

    /** "İnternetine ağır": a 4K copy the home line cannot bring as fast as it plays ([LineFit]). */
    private fun heavy(stream: MediaStream): Boolean =
        LineFit.heavy(stream.tags.resolution, stream.tags.sizeBytes, runtimeMinutes, film.isSeries)

    /**
     * Akıllı başlangıç (10 Aralık, "hız istiyorum"): from what LeXia knows of each add-on, the film
     * starts as soon as nothing better can come, instead of on a timer. Every add-on that has ever
     * brought a Türkçe dublaj copy (and is not slow) has answered, and either a Full HD source is
     * here or every add-on worth waiting for has answered. Until each add-on has a record, the
     * timers decide as before. One that finds nothing never says so: it is waited for as long as it
     * usually takes, no longer ([stillExpected]; 28 Aralık: the film stood seven seconds more for it).
     */
    private fun smartStart() {
        if (auto == Auto.NO || !searching || resumeSite.isNotEmpty() || favoriteName.isNotBlank() || streams.isEmpty()) return
        val records = memory.addonRecords()
        if (records.values.none { it.searches >= 3 }) return
        val choice = best() ?: return
        if (choice.tags.tier(tv) == 0) return
        if (dubFirst && stillExpected(memory.dubAddons(), records, patient = !rightSound(choice))) return
        val waitFor = (memory.worthWaiting() ?: return) - memory.slowAddons()
        if ((honestTier(choice) < 3 || gaveTrouble(choice)) && stillExpected(waitFor, records, patient = false)) return
        // Nothing dubbed is still on its way: no extra wait for one.
        waitedForDub = true
        playBestNow()
    }

    private val startLater = Runnable { smartStart() }

    /** One of [names] may still bring something: it has not answered, within its usual time. Looked at again when that is over. */
    private fun stillExpected(names: Set<String>, records: Map<String, SourceMemory.AddonRecord>, patient: Boolean): Boolean {
        val answered = NuvioSearch.notes.answered
        val waited = android.os.SystemClock.uptimeMillis() - maxOf(searchFrom, LeXiaNuvio.resumedAt)
        val left = names.filter { it !in answered }
            .maxOfOrNull { (records[it]?.patienceMs(patient) ?: SourceMemory.SLOW_ADDON_MS) - waited } ?: return false
        if (left <= 0) return false
        handler.removeCallbacks(startLater)
        handler.postDelayed(startLater, left)
        return true
    }

    /** [stream] is the same file as the source that just failed, from another site. */
    private fun twinOfFailed(stream: MediaStream): Boolean {
        val gone = lastFailedFile ?: return false
        return sameFile(stream, gone) && sourceName(stream).trim().lowercase() != sourceName(gone).trim().lowercase()
    }

    /** Two sources of one file: the same size to the byte (known) and the same picture. */
    private fun sameFile(a: MediaStream, b: MediaStream): Boolean =
        a.url != b.url && a.sizeBytes > 0 && a.sizeBytes == b.sizeBytes && a.tags.resolution == b.tags.resolution

    /** The time to start came and nothing that opens had been found: the first that comes starts (28 Aralık). */
    private var starved = false

    /** Waited once more for a Türkçe dublaj copy in this search. */
    private var waitedForDub = false

    private fun playBestNow() {
        handler.removeCallbacks(autoDeadline)
        if (resumeSite.isNotEmpty()) return
        if (auto == Auto.NO) return
        // No dubbed copy yet (or only where "Devam et" stalled last time) while add-ons still answer: a
        // little longer, once (it usually comes).
        if (searching && !waitedForDub && streams.none { it.url !in failed && rightSound(it) && !gaveTrouble(it) }) {
            waitedForDub = true
            handler.postDelayed(autoDeadline, AUTO_WAIT_MS)
            return
        }
        val order = ranked()
        if (order.isEmpty() && searching && (favoriteName.isBlank() || streams.isEmpty())) {
            // Still looked for: the page shows that it goes on, and the film still starts by itself.
            starved = true
            hideCurtain()
            return
        }
        auto = Auto.NO
        val choice = order.firstOrNull()
        if (choice == null) hideCurtain()
        updateStatus()
        if (choice == null && favoriteName.isNotBlank() && streams.isNotEmpty()) {
            status.text = "$favoriteName bu yapımı bulamadı  ·  ${streams.size} kaynak başka sağlayıcılardan, birini seç."
        }
        if (choice != null && !isFinishing) {
            val rival = order.getOrNull(1)?.takeIf { raceable(choice, it) }
            if (rival != null) race(choice, rival)
            else {
                play(choice)
                autoChosen = true
            }
        }
    }

    /** Incremented by every [play]: a race that has not ended yet starts nothing once a source was chosen. */
    private var raceId = 0

    /** [race] is asking its two sources: nothing plays yet, a key still means "I choose". */
    private var racing = false

    /** Two sources worth racing: both web addresses, the same sound (dubbed or not) and picture class. */
    private fun raceable(a: MediaStream, b: MediaStream): Boolean =
        a.url.startsWith("http") && b.url.startsWith("http") && a.url != b.url &&
            a.tags.turkish == b.tags.turkish && a.tags.otherDub == b.tags.otherDub && honestTier(a) == honestTier(b) && heavy(a) == heavy(b) &&
            // Answering first says nothing of stalling later.
            gaveTrouble(a) == gaveTrouble(b)

    /**
     * İki kaynak yarışı: the two sources LeXia would start are asked for their first bytes at the
     * same moment; the one that answers first is played (the better one when neither answers in
     * [RACE_MS], or both fail; the other one when the better one refused). A slow site no longer holds the film up.
     */
    private fun race(first: MediaStream, second: MediaStream) {
        val id = ++raceId
        val mine = generation
        racing = true
        status.text = "En hızlı kaynak seçiliyor…"
        val settled = java.util.concurrent.atomic.AtomicBoolean(false)
        val failedCount = java.util.concurrent.atomic.AtomicInteger(0)
        val from = System.nanoTime()
        // Who said no (not: was too slow to answer).
        val refused = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        fun neither() = if (first.url in refused && second.url !in refused) second else first
        fun start(s: MediaStream) = runOnUiThread {
            if (id != raceId || mine != generation || isFinishing || playing != null) return@runOnUiThread
            play(s)
            autoChosen = true
        }
        for (s in listOf(first, second)) {
            val probe = probe(s, RACE_MS)
            Thread {
                val ok = probe.answers()
                if (!ok && (System.nanoTime() - from) / 1_000_000 < RACE_MS - REFUSED_EDGE_MS) refused.add(s.url)
                if (ok && settled.compareAndSet(false, true)) start(s)
                else if (!ok && failedCount.incrementAndGet() == 2 && settled.compareAndSet(false, true)) start(neither())
            }.start()
        }
        handler.postDelayed({ if (settled.compareAndSet(false, true)) start(neither()) }, RACE_MS)
    }

    /** The first-byte questions still out ([race], "Devam et"); main thread only. */
    private val probes = ArrayList<com.nuvio.tv.LeXiaSourceProbe>()

    private fun probe(stream: MediaStream, totalMs: Long) =
        com.nuvio.tv.LeXiaSourceProbe(stream.url, stream.headers, RACE_MS, totalMs).also { probes.add(it) }

    /** Nothing is waited for any more: a race starts nothing now, and its questions are dropped. */
    private fun endRace() {
        raceId++
        racing = false
        if (probes.isEmpty()) return
        val left = probes.toList()
        probes.clear()
        // Closing a connection is network work: not on the main thread.
        Thread { left.forEach { it.cancel() } }.start()
    }

    /** The source's own subtitles, then the subtitle add-ons': the wanted language first, 24 at most. */
    private fun subtitlesFor(stream: MediaStream): List<SubtitleTrack> {
        val wanted = prefs.playSubLang.takeIf { it != "off" }.orEmpty().ifBlank { Lang.device() }
        fun rank(s: MediaSubtitle) = if (Lang.code(s.language).ifBlank { Lang.code(s.label) } == wanted) 0 else 1
        return (stream.subtitles + addonSubtitles.sortedBy { rank(it) })
            .distinctBy { it.url }
            .take(24)
            .map { SubtitleTrack(it.url, language = it.language, label = it.label) }
    }

    /**
     * The site of "Devam et"'s last source has answered with a fresh address before the old one did: its
     * source starts, the same one by name if there, else the site's best; with the sound that was watched.
     */
    private fun playResumeSite() {
        val mine = streams.filter { it.url !in failed && siteOf(it) == resumeSite && (rightSound(it) || dubFirst && !resumeDubbed) }
        val choice = mine.firstOrNull { it.name == resumeName } ?: ranked(mine).firstOrNull() ?: mine.firstOrNull() ?: return
        if (isFinishing) return
        status.text = "Kaldığın yerden açılıyor  ·  ${sourceName(choice)}"
        resumeTry = choice
        play(choice)
    }

    private fun play(stream: MediaStream) {
        playingByHand = byHand
        byHand = false
        endRace()
        handler.removeCallbacks(autoDeadline)
        resumeSite = ""
        handler.removeCallbacks(tryNext)
        auto = Auto.NO
        autoChosen = false
        // Learned only once it really plays ([seen], [watched]).
        session = Session(mediaKey, film, stream, playback.resumePositionMs(mediaKey), playback.isFinished(mediaKey))
        com.nuvio.tv.LeXiaCinema.enabled = prefs.cinemaMode
        com.nuvio.tv.LeXiaCinema.accent = filmAccent
        com.nuvio.tv.LeXiaCinema.light = Fx.lite
        val ep = if (film.isSeries) episodes.getOrNull(episodeIndex) else null
        // The pause screen's story: Turkish only (an add-on's English one is not shown, TV 30 Kasım).
        com.nuvio.tv.LeXiaCinema.description = if (film.isSeries) "" else film.overview
        com.nuvio.tv.LeXiaCinema.descriptionOf = ep?.let { "${it.season}:${it.episode}" }.orEmpty()
        playingSeries = if (film.isSeries) mediaKey else ""
        com.nuvio.tv.LeXiaEpisodeWords.show = null
        tellPlayer()
        if (prefs.nuvioPlayer) {
            playInNuvio(stream)
            return
        }
        val intent = try {
            PlayerActivity.intent(
                this,
                stream.url,
                playbackTitle,
                mediaKey,
                stream.headers,
                subtitlesFor(stream),
                watchKey = film.key,
                markWatchedOnCompletion = !film.isSeries,
                nextTitle = nextEpisode()?.first.orEmpty(),
                fromSourceList = true,
                logo = film.logo,
                filmTitle = film.title
            )
        } catch (e: Exception) {
            hideCurtain()
            status.text = Names.why(e, "Oynatıcı açılamadı.")
            return
        }
        // A remembered source ("Devam et") gets 12 s to show the picture; then the list opens instead.
        // No picture in time: back to the list (the next best starts by itself if LeXia chose it);
        // never stuck on the opening picture (TV, 10 Aralık).
        intent.putExtra(LeXiaPlayerActivity.EXTRA_QUICK_FAIL, if (resumeTry?.url == stream.url) "12000" else QUICK_FAIL_MS)
        if (playingByHand) intent.putExtra(LeXiaPlayerActivity.EXTRA_RESCUE, LeXiaPlayerActivity.RESCUE_MANUAL)
        watchdog(intent, stream)
        playing = stream
        onNow = null
        lent = emptyList()
        focusedUrl = stream.url
        startActivityForResult(intent, REQUEST_PLAY)
    }

    /** Where the film stops, for the player to write in LeXia's record while it plays [opened]. */
    private fun record(opened: Session?): LeXiaProgress {
        val store = MediaPlaybackStore(this)
        val watchKey = film.key
        val markWatched = !film.isSeries
        // The player names an episode "<series id>:<season>:<episode>"; LeXia's record keeps it
        // under the episode list's own id when an add-on names it otherwise ("tmdb:…:1:2"), so the
        // list, the poster and "Devam et" find it.
        fun local(key: String): String {
            if (!film.isSeries) return key
            val m = EPISODE_END.find(key) ?: return key
            val s = m.groupValues[1].toInt()
            val e = m.groupValues[2].toInt()
            return episodes.firstOrNull { it.season == s && it.episode == e && EPISODE_END.find(it.id)?.value == m.value }?.id ?: key
        }
        fun finished(key: String) {
            opened?.let { it.finished = true; watched(it) }
            if (film.isSeries) DozeWatch.finished(watchKey, key)
            store.finish(key)
            store.saveLast(watchKey, key)
            // The lists are read and written again off the main thread: the player calls this
            // while the credits play, and a hitch there is seen.
            val app = applicationContext
            val watchedKey = watchKey.takeIf { markWatched && it.isNotBlank() }
            Thread {
                try {
                    if (watchedKey != null && watchedKey !in prefs.watched) prefs.watched = prefs.watched + watchedKey
                    WatchHistory(app).finished(film, key)
                } catch (_: Throwable) {
                }
            }.start()
            Sleep.playbackFinished(applicationContext)
            if (markWatched) justFinished = true
        }
        return object : LeXiaProgress {
            // A place kept before episodes were named by the list's id stays under the player's name.
            override fun positionMs(key: String): Long =
                store.resumePositionMs(local(key)).takeIf { it > 0L } ?: store.resumePositionMs(key)
            override fun durationMs(key: String): Long =
                store.durationMs(local(key)).takeIf { it > 0L } ?: store.durationMs(key)
            override fun save(key: String, positionMs: Long, durationMs: Long, creditsMs: Long): Boolean {
                val own = local(key)
                // It plays: the picture came; a minute in, it was watched (the next episode played on in place too).
                if (opened != null) {
                    val same = own == opened.key
                    if (positionMs > (if (same) opened.from else 0L) + 5_000L) seen(opened)
                    if (if (same) opened.minuteAt(positionMs) else positionMs >= 60_000L) watched(opened)
                }
                // Another source chosen in the player starts at 0 while it loads, and the player may
                // save that 0: it must not wipe the place just left (a switch resumes from it, TV
                // 24 Kasım: "kaynak değiştirince bölüm baştan açılıyor"). However old the place is: a
                // "Devam et" a day later whose source stalls must not lose yesterday's minute. A real
                // restart from the beginning saves its true place a few seconds later anyway.
                if (positionMs < 5_000L && store.resumePositionMs(own) > 60_000L) return false
                val over = store.save(own, positionMs, durationMs, creditsMs)
                if (over) finished(own) else if (letGo) store.saveLast(watchKey, own) else store.saveLastPlayed(watchKey, own, positionMs)
                if (film.isSeries) DozeWatch.at(store, watchKey, own, positionMs)
                return over
            }
            override fun finished(key: String) = finished(local(key))
            private fun of(url: String): MediaStream? =
                (streams + heldPart.orEmpty() + lent).firstOrNull { it.url == url } ?: listOfNotNull(onNow, playing).firstOrNull { it.url == url }
            private fun site(url: String): String? = of(url)?.let { siteOf(it) }
            override fun subtitleDelayMs(url: String): Int? = of(url)?.let { memory.usualSubtitleDelay(sourceName(it)) }
            override fun plays(now: LeXiaLeft) {
                onNow = if (!now.changed) null else known(now.url, now.addonName, now.name)?.let { if (it.url == now.url) it else it.copy(url = now.url) } ?: MediaStream(now.addonName, now.name, now.description.take(400), now.url, now.headers, emptyList())
            }
            override fun soundDelayMs(url: String): Int? = site(url)?.let { store.soundDelayMs(watchKey, it) }
            override fun louderDb(): Int = store.louderDb(watchKey)
            override fun keepSound(url: String, delayMs: Int?, louderDb: Int?) {
                if (delayMs != null) site(url)?.let { store.saveSoundDelay(watchKey, it, delayMs) }
                if (louderDb != null) store.saveLouder(watchKey, louderDb)
            }
            override fun left(now: LeXiaLeft) {
                if (opened != null) left(opened, now.elsewhere?.let { local(it) } ?: opened.key, now)
            }
        }
    }

    /**
     * NuvioTV's own player screen for [stream]. Where the film was left goes to LeXia's record
     * (the "Devam et" button reads it); its subtitles and the add-ons' go with it.
     */
    private fun playInNuvio(stream: MediaStream) {
        progressRecord = record(session)
        LeXiaPlayerActivity.progress = progressRecord
        publishCredits()
        titleLook?.ready()
        // The audio and subtitle languages chosen in LeXia's settings, for Nuvio's player too.
        try { com.nuvio.tv.LeXiaNuvio.syncLanguages(this, prefs.playAudioLang, prefs.playSubLang, prefs.playSubSmart) } catch (_: Exception) { }
        val episode = if (film.isSeries) episodes.getOrNull(episodeIndex) else null
        val season = episode?.season ?: typedSeason.takeIf { film.isSeries && it > 0 }
        val number = episode?.episode ?: typedEpisode.takeIf { film.isSeries && it > 0 }
        fun image(path: String, size: String) =
            path.takeIf { it.isNotBlank() }?.let { if (it.startsWith("http")) it else "https://image.tmdb.org/t/p/$size$it" }
        val subtitles = subtitlesFor(stream).mapIndexed { i, track ->
            NuvioSubtitle(
                id = "lexia-$i",
                url = track.uri,
                lang = track.language.ifBlank { "und" },
                addonName = track.label.ifBlank { stream.addonName },
                addonLogo = null,
                isStreamProvided = i < stream.subtitles.size
            )
        }
        // More pieces at once for a 4K film only; in the background, the player opens meanwhile.
        val app = applicationContext
        val fourK = stream.tags.resolution >= 2160
        Thread { try { com.nuvio.tv.LeXiaFourK.fitLines(app, fourK) } catch (_: Exception) { } }.start()
        val intent = LeXiaPlayerActivity.intent(
            this,
            streamUrl = stream.url,
            title = film.title,
            contentId = imdb.ifBlank { "tmdb:${film.id}" },
            contentType = if (film.isSeries) "series" else "movie",
            videoId = mediaKey,
            season = season,
            episode = number,
            episodeTitle = episode?.let { EpisodeWords.name(it, localSeries) }?.takeIf { it.isNotEmpty() },
            year = film.year.takeIf { it.isNotBlank() },
            poster = image(film.poster, "w500"),
            backdrop = image(film.backdrop, "w1280"),
            // Sharp on the pause screen, where it is largest (560 dp wide).
            logo = image(film.logo, Img.logoSize(film.logo, dp(560))),
            headers = stream.headers,
            streamName = stream.name,
            addonName = stream.addonName,
            streamDescription = stream.description.takeIf { it.isNotBlank() },
            filename = stream.fileName.takeIf { it.isNotBlank() },
            subtitles = subtitles
        )
        // A remembered source ("Devam et") gets 12 s to show the picture; then the list opens instead.
        // No picture in time: back to the list (the next best starts by itself if LeXia chose it);
        // never stuck on the opening picture (TV, 10 Aralık).
        intent.putExtra(LeXiaPlayerActivity.EXTRA_QUICK_FAIL, if (resumeTry?.url == stream.url) "12000" else QUICK_FAIL_MS)
        if (playingByHand) intent.putExtra(LeXiaPlayerActivity.EXTRA_RESCUE, LeXiaPlayerActivity.RESCUE_MANUAL)
        watchdog(intent, stream)
        playing = stream
        onNow = null
        lent = emptyList()
        focusedUrl = stream.url
        startActivityForResult(intent, REQUEST_PLAY)
    }

    /** "film" or "dizi": a site's record is kept for each ([SourceMemory.kindFit]). */
    private val kindName: String get() = if (film.isSeries) "dizi" else "film"

    /**
     * Oynatma kurtarma (15 Aralık): while the player is up and its source keeps stalling, it asks
     * here for the next best sources of the same film or episode (off the main thread). The list's
     * own order decides (the TV, Türkçe dublaj, the picture class, every site's record); the sound
     * stays Türkçe if it was and the picture is not made worse while a source as good is there.
     */
    private val rescueOptions: (String, Set<String>) -> List<com.nuvio.tv.LeXiaRescue.Option> = { current, tried ->
        val task = java.util.concurrent.FutureTask {
            Triple(elsewhere(), HashSet(failed.keys), (streams + heldPart.orEmpty()).distinctBy { it.url } to (onNow ?: playing))
        }
        runOnUiThread(task)
        val (there, broken, here) = try { task.get(3, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) { Triple(null, emptySet<String>(), emptyList<MediaStream>() to null) }
        // Gone on to another episode in the player: only that one's own sources ([nextSoon] kept them).
        val all = if (there == null) here.first else memory.kept(there).also { lent = it }
        val on = here.second
        val pool = all.filter {
            it.url.startsWith("http") && it.infoHash.isBlank() && it.url != current && it.url !in tried && it.url !in broken
        }
        rescueChoices(ranked(pool), on).take(6).map { s ->
            com.nuvio.tv.LeXiaRescue.Option(
                url = s.url, headers = s.headers, name = s.name, addonName = s.addonName,
                description = s.description, sizeBytes = s.sizeBytes, fileName = s.fileName
            )
        }
    }

    /** The id of the episode the player went on to by itself; null while it is on the one it was opened with. */
    private fun elsewhere(): String? {
        if (!film.isSeries) return null
        val at = EPISODE_AT.matchEntire(com.nuvio.tv.LeXiaRescue.at)?.groupValues?.let { it[1].toInt() to it[2].toInt() } ?: return null
        val opened = episodes.getOrNull(episodeIndex)?.let { it.season to it.episode } ?: (typedSeason to typedEpisode)
        return if (at == opened) null else episodeId(at.first, at.second)
    }

    private fun episodeId(s: Int, e: Int) = episodes.firstOrNull { it.season == s && it.episode == e }?.id
        ?: "${imdb.ifBlank { "tmdb:${film.id}" }}:$s:$e"

    /** The player's own list of sources: named, marked and ordered as on this page. */
    private val playerSources: (List<com.nuvio.tv.LeXiaSources.Given>) -> List<com.nuvio.tv.LeXiaSources.Row> = { given ->
        val at = java.util.IdentityHashMap<MediaStream, Int>()
        val pool = given.mapIndexed { i, g ->
            MediaStream(g.addonName, g.name, g.description, g.url, emptyMap(), emptyList(), fileName = g.fileName, sizeBytes = g.sizeBytes).also { at[it] = i }
        }
        // (With a favourite site only its own are ranked: the rest come after them, none is left out.)
        // Near the source playing now: the next episode comes from the same site when it is as good.
        val order = (onNow ?: playing)?.let { ranked(pool, signature(it)) } ?: ranked(pool)
        val there = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<MediaStream, Boolean>()).apply { addAll(order) }
        (order + pool.filter { it !in there }).map { s -> com.nuvio.tv.LeXiaSources.Row(at.getValue(s), sourceName(s), s.tags.words(film.turkishMade), s.tags.sizeName) }
    }

    /** Of the ranked [order]: keeps a Türkçe dublaj dubbed and the picture class, when such sources are there. */
    private fun rescueChoices(order: List<MediaStream>, now: MediaStream?): List<MediaStream> {
        var out = order.filter { it.tags.tier(tv) > 0 }.ifEmpty { order }
        if (now == null) return out
        if (now.tags.turkish == "Dublaj") out = out.filter { it.tags.turkish == "Dublaj" }.ifEmpty { out }
        val tier = honestTier(now)
        return out.filter { honestTier(it) >= tier }.ifEmpty { out }
    }

    /** What a switch in the player did: the site's record learns it; a kept switch is what "Devam et" opens next. */
    private val rescueReport: (com.nuvio.tv.LeXiaRescue.Option, Boolean, String, Long) -> Unit = { o, ok, reason, ms ->
        runOnUiThread { rescued(o.url, ok, reason, ms) }
    }

    private fun rescued(url: String, ok: Boolean, reason: String, ms: Long) {
        if (reason == com.nuvio.tv.LeXiaRescue.REASON_LEFT) {
            // It had played: its address is not tried again by itself, its site is not blamed.
            failed[url] = "Oynatırken kesildi"
            return
        }
        val own = (streams + heldPart.orEmpty()).firstOrNull { it.url == url }
        val stream = own ?: lent.firstOrNull { it.url == url } ?: return
        val site = sourceName(stream)
        val kind = kindName
        val key = if (own != null) mediaKey else elsewhere() ?: mediaKey
        val old = session?.stream
        if (ok) {
            // The film goes on from it: "Devam et" opens this one; the stalling one did worse with this kind.
            // (Another episode's: that one's record is written as the player is left, [left].)
            if (own != null) session?.let { it.stream = stream; if (it.seen) keepSource(it) }
            val oldSite = old?.takeIf { own != null }?.let { sourceName(it) }
            worker.submit {
                memory.played(site)
                if (ms > 0) memory.started(site, ms)
                memory.kindPlayed(site, kind, ok = true)
                if (oldSite != null && oldSite != site) memory.kindPlayed(oldSite, kind, ok = false)
            }
        } else {
            failed[url] = "Oynatırken denendi, açılmadı"
            failedSites.add(site.trim().lowercase())
            worker.submit {
                memory.failed(site)
                memory.kindPlayed(site, kind, ok = false)
                memory.drop(key, url)
            }
        }
    }

    /** The picture class, one lower for a Full HD label from a site that usually plays less. */
    private fun honestTier(stream: MediaStream): Int {
        val t = stream.tags.tier(tv)
        return if (t == 3 && memory.overstates(sourceName(stream))) 2 else t
    }

    /** What the player checks for LeXia: the known length (another film or episode), the site's subtitle timing. */
    private fun watchdog(intent: Intent, stream: MediaStream) {
        val minutes = runtimeMinutes
        if (minutes >= 20) intent.putExtra(LeXiaPlayerActivity.EXTRA_EXPECT_MIN, minutes.toString())
        val delay = memory.usualSubtitleDelay(sourceName(stream))
        if (delay != 0) intent.putExtra(LeXiaPlayerActivity.EXTRA_SITE_SUB_DELAY, delay.toString())
        val age = film.cert.ifBlank { TmdbDiscover.knownCert(film.kind, film.id).orEmpty() }
        if (age.endsWith("+")) intent.putExtra(LeXiaPlayerActivity.EXTRA_AGE, age)
        // The opening shows what this source is as badges (17 Aralık).
        val badges = stream.tags.words(film.turkishMade)
        if (badges.isNotEmpty()) intent.putExtra(LeXiaPlayerActivity.EXTRA_BADGES, badges.joinToString("|"))
        // The film's character for the player's sound: heard with "Filme göre ses" on, which can be turned on in the player too.
        SoundCharacter.of(film.genres, film.isSeries).takeIf { it.isNotEmpty() }
            ?.let { intent.putExtra(LeXiaPlayerActivity.EXTRA_SOUND, it) }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PLAY) return
        hideCurtain()
        fitSound()
        val failedNow = resultCode == PlayerActivity.RESULT_FAILED
        if (!failedNow) resumeChain = false
        val startMs = data?.getLongExtra(LeXiaPlayerActivity.RESULT_START_MS, -1L) ?: -1L
        // What this opening really did; the old player keeps no start time, so the place it saved tells.
        val opened = session
        session = null
        if (opened != null && !failedNow) {
            val store = MediaPlaybackStore(this)
            val place = store.resumePositionMs(opened.key)
            val savedNow = store.updatedAt(opened.key) >= opened.opened
            if (startMs > 0 || (savedNow && place > opened.from + 5_000L)) seen(opened)
            if (savedNow && opened.minuteAt(place)) watched(opened)
            // Watched to the end now (the player said it ended): İzlediklerim counts it. Not an old
            // "İzlendi" of a film opened again for a minute, nor a source that would not open.
            if (!opened.finished && (resultCode == RESULT_OK || resultCode == PlayerActivity.RESULT_NEXT || !opened.done) &&
                store.isFinished(opened.key)) {
                opened.finished = true
                watched(opened)
                WatchHistory(applicationContext).finished(opened.film, opened.key)
                Sleep.playbackFinished(applicationContext)
            }
        }
        // "Beğenmedim, bırak" in the player: this page goes too, "Geri al" stands on the one under it.
        if (resultCode == LeXiaPlayerActivity.RESULT_LEAVE) {
            letGo = true
            justFinished = false
            val p = film
            val store = MediaPlaybackStore(applicationContext)
            val back = Leave.go(prefs, store, p)
            Glass.undoNext(Leave.line(p)) { page -> back(); (page as? Leave.Page)?.leftChanged(p) }
            finish()
            return
        }
        // A film offered while the credits rolled: its page opens in place of this one.
        if (resultCode == LeXiaPlayerActivity.RESULT_SUGGEST) {
            val chosen = suggested.getOrNull(data?.getIntExtra(LeXiaPlayerActivity.RESULT_SUGGESTION, -1) ?: -1)
            if (chosen != null) {
                justFinished = false
                DetailActivity.open(this, chosen)
                finish()
                return
            }
        }
        // The episode it went on to in there: this page goes on from that one.
        val at = data?.getStringExtra(LeXiaPlayerActivity.RESULT_AT)?.let { EPISODE_END.find(it) }?.groupValues?.let { it[1].toInt() to it[2].toInt() }
            ?.takeIf { film.isSeries }
        val first = playing
        // What the player was on when it closed: what did not open, what the next episode goes on from, whose site the
        // subtitle's timing and the picture are. Not always what it was opened with (28 Aralık).
        val stream = data?.getStringExtra(LeXiaPlayerActivity.RESULT_ON_URL)?.takeIf { first != null && it != first.url }?.let { url ->
            val name = data.getStringExtra(LeXiaPlayerActivity.RESULT_ON_NAME).orEmpty()
            val addonName = data.getStringExtra(LeXiaPlayerActivity.RESULT_ON_ADDON).orEmpty()
            known(url, addonName, name)?.let {
                // (The same source, its link renewed by the player: still the one it was opened with.)
                if (it.url == url) it else if (at == null && it.url == first?.url) first else it.copy(url = url)
            } ?: MediaStream(addonName, name, data.getStringExtra(LeXiaPlayerActivity.RESULT_ON_WORDS).orEmpty().take(400), url, emptyMap(), emptyList())
        } ?: onNow.takeIf { !failedNow } ?: first
        playing = null
        onNow = null
        lent = emptyList()
        if (at != null) {
            // What was still being looked for was the first one's.
            cancelSearch()
            heldPart = null
            renderHeld = false
            mediaKey = episodeId(at.first, at.second)
            episodeIndex = episodes.indexOfFirst { it.season == at.first && it.episode == at.second }
            if (episodeIndex >= 0) season = at.first else { typedSeason = at.first; typedEpisode = at.second }
        }
        com.nuvio.tv.LeXiaNuvio.pauseSearches(this, false)
        heldPart?.let { heldPart = null; renewed(it); addStreams(it) }
        if (renderHeld) { renderHeld = false; if (streams.isNotEmpty()) renderNow() }
        val wasAuto = autoChosen
        autoChosen = false
        val withheld = if (failedNow) data?.getStringExtra(LeXiaPlayerActivity.RESULT_WITHHELD) else null
        // Only the words change: what counts against the site and what is tried next stay as they were.
        val why = PlayFailure.of(data?.getStringExtra(LeXiaPlayerActivity.RESULT_REASON), failedNow && PlayFailure.online(this))
            .let { if (withheld == null) it else PlayFailure(withheld, it.sourceFault, it.tryAnother) }
        if (withheld != null) {
            val app = applicationContext
            Perf.later("withheld") { WithheldRecord.write(app, withheld) }
        }
        // What LeXia learns about the site: it would not open, or it played. A dropped connection or
        // a picture this TV cannot show is not the site's fault.
        if (stream != null && failedNow) {
            val site = sourceName(stream)
            // (What the rescue tried and gave up in the player was told already.)
            if (why.sourceFault && stream.url !in failed) {
                memory.failed(site)
                memory.kindPlayed(site, kindName, ok = false)
                failedSites.add(site.trim().lowercase())
            }
            // A dropped connection says nothing about the source: it stays in the list and in "Devam et".
            if (why.tryAnother) {
                val key = mediaKey
                val last = opened?.stream?.url?.takeIf { opened.stream === stream || first === stream }
                worker.submit {
                    memory.drop(key, stream.url)
                    val kept = memory.lastPlayed(key)?.url
                    if (kept != null && (kept == stream.url || kept == last)) memory.forgetPlayed(key)
                }
            }
        }
        // What it was opened with played, whatever it was changed for later: its record is its own.
        if (first != null && (!failedNow || stream !== first)) {
            val site = sourceName(first)
            if ((opened?.seen == true || opened?.finished == true) && !opened.learned) {
                // Its picture came this time (not a place or an "İzlendi" kept from before). How
                // steadily it played (takılma hafızası): one that kept stopping is not forgiven.
                val playedMs = data?.getLongExtra(LeXiaPlayerActivity.RESULT_PLAYED_MS, 0L) ?: 0L
                val shook = playedMs > 0 && PlayFailure.online(this) && memory.playback(
                    site, playedMs,
                    data?.getIntExtra(LeXiaPlayerActivity.RESULT_STALLS, 0) ?: 0,
                    data?.getLongExtra(LeXiaPlayerActivity.RESULT_STALL_MS, 0L) ?: 0L
                )
                // (Changed before its own picture came: nothing was seen of it.)
                if (stream === first || playedMs > 0 || startMs > 0) {
                    memory.played(site, heal = !shook)
                    if (opened.stream === first) memory.kindPlayed(site, kindName, ok = !shook)
                }
            }
            // How fast it started, for "Hızlı açılıyor" and the order of the list.
            if (startMs > 0) {
                memory.started(site, startMs)
                Timings.add(this, Timings.PLAYER, startMs)
            }
        }
        if (stream != null) {
            val site = sourceName(stream)
            // What really played: a site that labels 720p as 1080p goes back a class; its usual subtitle timing.
            val height = data?.getIntExtra(LeXiaPlayerActivity.RESULT_HEIGHT, 0) ?: 0
            if (height > 0) memory.realHeight(site, stream.tags.resolution, height)
            if (data?.hasExtra(LeXiaPlayerActivity.RESULT_SUB_DELAY) == true && !failedNow) {
                memory.subtitleDelay(site, data.getIntExtra(LeXiaPlayerActivity.RESULT_SUB_DELAY, 0))
            }
        }
        // A film just watched to the end: one question, so "Sana göre" learns from it.
        if (justFinished && !film.isSeries && resultCode != PlayerActivity.RESULT_FAILED) {
            justFinished = false
            askLiked()
            return
        }
        val resumed = resumeTry
        resumeTry = null
        // The player calls 90 % the end; a place still kept says it was left before its credits.
        val stopped = resultCode == RESULT_OK && MediaPlaybackStore(this).resumePositionMs(mediaKey) > 0L
        when (if (stopped) RESULT_CANCELED else resultCode) {
            PlayerActivity.RESULT_FAILED -> {
                lastFailure = why.text
                if (stream != null) {
                    failed[stream.url] = data?.getStringExtra(LeXiaPlayerActivity.RESULT_WITHHELD_SHORT) ?: why.text
                    lastFailedFile = stream
                    if (remembered("choices") == signature(stream)) remember("choices", "")
                }
                if (at != null) {
                    // It would not open in the episode gone on to: that one's own sources, from where it stands.
                    if (stream != null) failedThere = stream.url to (failed[stream.url] ?: why.text)
                    val by = if (why.tryAnother) Auto.BEST else Auto.NO
                    if (episodeIndex >= 0) loadEpisodeStreams(episodeIndex, by) else loadTypedEpisode(at.first, at.second, by)
                    return
                }
                // (Also when the player had gone on to another source meanwhile, and that one failed.)
                val resumedFailed = stream != null && resumed != null && first?.url == resumed.url
                if (resumedFailed) {
                    resumeChain = true
                    // "Devam et": the last source no longer opens (its address expired, or it was too
                    // slow). Not the list (TV, 9 Aralık: "açar gibi yapıp kaynak sayfasına attı"): the
                    // best other source opens by itself from the same minute; still searching, the
                    // best one when the search ends. Only with the connection down, the list.
                    resumeSite = ""
                    auto = if (why.tryAnother) Auto.BEST else Auto.NO
                    status.text = "Son kaynak açılmadı  ·  " + if (why.tryAnother) "en iyi kaynak açılıyor…" else "${why.text}  ·  Bir kaynak seç"
                }
                if (streams.isNotEmpty()) renderStreams()
                // LeXia chose that one (or "Devam et" did): the next best is tried by itself, after a
                // moment to read why. A few tries at most; when the connection is down, none.
                // "Devam et" while the search still runs: not the first that came (TV, 10 Aralık: "rastgele
                // seçiyor"), the best after a few more seconds of answers.
                val waitMore = resumedFailed && why.tryAnother && searching
                if (waitMore) handler.postDelayed(autoDeadline, AUTO_WAIT_MS)
                val next = if (!waitMore && (wasAuto || resumedFailed) && why.tryAnother &&
                    autoRetries < (if (resumeChain) MAX_RESUME_RETRIES else MAX_AUTO_RETRIES)) best() else null
                // Another try is coming: the player's dark opening stays, not the list.
                if (next != null || waitMore) showCurtain()
                // Nothing else found yet: the search's end opens the best ([searchDone], auto stays BEST);
                // nothing at all: the list, said plainly.
                if (resumedFailed && next == null && !searching) {
                    auto = Auto.NO
                    status.text = "Son kaynak açılmadı  ·  ${why.text}  ·  Bir kaynak seç"
                }
                if (next != null) auto = Auto.NO
                if (next != null) {
                    autoRetries++
                    nextTry = next
                    status.text = "${why.text}  ·  Sonraki kaynak açılıyor: ${sourceName(next)}" +
                        whyChosen(next).takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    handler.postDelayed(tryNext, RETRY_PAUSE_MS)
                } else if (wasAuto && stream != null && (stream.url != resumed?.url)) {
                    // LeXia stops trying by itself: said plainly, with what to do, not a silent list.
                    val tried = autoRetries + 1
                    status.text = if (!why.tryAnother) "${why.text}  ·  Bağlantı düzelince bir kaynak seç"
                        else "${why.text}  ·  " + (if (tried > 1) "$tried kaynak denendi, " else "") + "listeden başka bir kaynak seç"
                }
                // Back on the page after a source would not open and nothing else is being tried (TV,
                // 13 Aralık: one source was left, "kaynak çıkmıyor"): the sources are looked for again,
                // fresh addresses in place of the ones that went stale; the page then works as on
                // opening (the best one may start by itself). Once per film, with the connection up.
                if (next == null && why.tryAnother && researchedFor != mediaKey) {
                    if (searching) againWhy = why.text else lookAgain(why.text)
                }
            }
            PlayerActivity.RESULT_NEXT -> {
                // The next episode starts on the source this one played from.
                if (stream != null) remember("choices", signature(stream))
                // NuvioTV's player names the episode it moves on to (it may have played on in place).
                val s = data?.getIntExtra(LeXiaPlayerActivity.RESULT_SEASON, -1) ?: -1
                val e = data?.getIntExtra(LeXiaPlayerActivity.RESULT_EPISODE, -1) ?: -1
                val named = episodes.indexOfFirst { it.season == s && it.episode == e }
                if (named >= 0) {
                    loadEpisodeStreams(named, Auto.NEXT_EPISODE)
                    return
                }
                if (s > 0 && e > 0 && episodes.isEmpty()) {
                    loadTypedEpisode(s, e, Auto.NEXT_EPISODE)
                    return
                }
                val next = nextEpisode()
                if (next != null) next.second(Auto.NEXT_EPISODE) else loadEpisodes()
            }
            RESULT_OK -> {
                if (!film.isSeries) {
                    finish()
                    return
                }
                // Watched to the end: the episode list opens on the one after it.
                if (episodeIndex >= 0) episodes.getOrNull(episodeIndex + 1)?.let { remember("episodes", it.id) }
                // The season's last episode: a small celebration card first.
                val cur = episodes.getOrNull(episodeIndex)
                if (cur != null && MediaPlaybackStore(this).isFinished(mediaKey) &&
                    episodes.none { it.season == cur.season && it.episode > cur.episode }) {
                    val nextFirst = episodes.filter { it.season == cur.season + 1 }.minByOrNull { it.episode }
                        ?.takeIf { e -> e.released.isBlank() || (Episodes.daysUntil(e.released.take(10)) ?: 1) <= 0 }
                    val nextIndex = nextFirst?.let { episodes.indexOf(it) } ?: -1
                    SeasonDone.show(this, film, cur.season, episodes.filter { it.season == cur.season },
                        if (nextIndex >= 0) ({ loadEpisodeStreams(nextIndex, Auto.NEXT_EPISODE) }) else null
                    ) { loadEpisodes() }
                    return
                }
                loadEpisodes()
            }
            // Left in the episode gone on to: the list of episodes, on that one (the sources here are the first one's).
            else -> if (at != null) {
                if (episodeIndex >= 0) remember("episodes", mediaKey)
                loadEpisodes()
            } else if (streams.isNotEmpty()) renderStreams()
        }
    }

    /** "Beğendin mi?" after a film; answered once per film (Beğendim / Bana önerme on its page). */
    private fun askLiked() {
        val key = film.key
        if (key.isBlank() || key in prefs.liked || key in prefs.disliked) {
            finish()
            return
        }
        showLikedScreen(key)
    }

    /** The full-screen "Nasıldı?" over the film's picture, while it is shown (Back closes the page). */
    private var likedScreen: View? = null

    /**
     * The player's opening, as it looks there: black, the film's picture soft and dim, dark corners,
     * the logo (or name) faint in the middle, one quiet line under it. Laid over the page at once
     * (the player closing shows it, never the list) and taken down when the next player has opened
     * or LeXia stops trying.
     */
    private fun showCurtain() {
        if (curtain != null || isFinishing) return
        val box = android.widget.FrameLayout(this)
        box.setBackgroundColor(Color.BLACK)
        box.isFocusable = false
        val picture = ImageView(this)
        picture.scaleType = ImageView.ScaleType.CENTER_CROP
        box.addView(picture, android.widget.FrameLayout.LayoutParams(-1, -1))
        // Asked small and melted, as there: a few milliseconds, off the main thread (26 Aralık: only stretched, it was a
        // bad picture six times its size, not a soft one).
        if (film.backdrop.isNotBlank()) {
            val url = if (film.backdrop.startsWith("http")) film.backdrop else "https://image.tmdb.org/t/p/w300${film.backdrop}"
            picture.alpha = 0f
            Thread {
                val soft = (try { Net.bitmap(url, 300, true) } catch (_: Exception) { null })?.let { Fx.soften(it) } ?: return@Thread
                runOnUiThread {
                    if (curtain !== box) return@runOnUiThread
                    picture.setImageBitmap(soft)
                    picture.animate().alpha(0.55f).setDuration(if (Fx.lite) 0L else 250L).start()
                }
            }.start()
        }
        val w = resources.displayMetrics.widthPixels
        box.addView(View(this).apply {
            background = GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                colors = intArrayOf(Color.TRANSPARENT, Color.argb(140, 0, 0, 0), Color.BLACK)
                gradientRadius = w * 0.62f
            }
        }, android.widget.FrameLayout.LayoutParams(-1, -1))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val name = TextView(this).apply {
            text = film.title
            textSize = 30f
            setTextColor(Color.argb(56, 255, 255, 255))
            typeface = ui.font(800)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(600)
        }
        col.addView(name, LinearLayout.LayoutParams(-2, -2))
        if (film.logo.isNotBlank()) {
            // As large as there and in the same place: it does not jump from one to the other.
            val wide = dp(com.nuvio.tv.LeXiaLogo.OPENING_WIDE)
            val tall = dp(com.nuvio.tv.LeXiaLogo.OPENING_TALL)
            val logo = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                alpha = 0.22f
                visibility = View.GONE
            }
            val place = android.widget.FrameLayout(this)
            place.addView(logo, android.widget.FrameLayout.LayoutParams(wide, tall, Gravity.CENTER))
            col.addView(place, 0, LinearLayout.LayoutParams(wide, tall))
            col.removeView(name)
            place.addView(name, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            // Its name only when the logo does not come: not one after the other.
            name.visibility = View.INVISIBLE
            Img.load(this, Img.logoSize(wide), film.logo, wide, logo, opaque = false, logo = true) { ok ->
                val b = if (ok) Img.bitmapOf(logo) else null
                if (b != null) {
                    val (w1, h1) = HomeLook.logoSize(b.width, b.height, wide.toFloat(), tall.toFloat(), Float.MAX_VALUE)
                    logo.layoutParams = logo.layoutParams.apply { width = w1; height = h1 }
                    logo.visibility = View.VISIBLE
                } else name.visibility = View.VISIBLE
            }
        }
        col.addView(TextView(this).apply {
            text = "Başka kaynak deneniyor…"
            textSize = 13f
            letterSpacing = 0.04f
            setTextColor(Color.argb(150, 255, 255, 255))
            typeface = ui.font(600)
            gravity = Gravity.CENTER
            // The room of the badges that stand here in the opening.
        }, LinearLayout.LayoutParams(-2, dp(30)).apply { topMargin = dp(26) })
        box.addView(col, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        (window.decorView.findViewById<ViewGroup>(android.R.id.content)).addView(box, android.widget.FrameLayout.LayoutParams(-1, -1))
        curtain = box
    }

    private fun hideCurtain() {
        val c = curtain ?: return
        curtain = null
        (c.parent as? ViewGroup)?.removeView(c)
    }

    /**
     * A film watched to the end: its picture fills the screen, its name in its own light, "Nasıldı?"
     * and three round buttons (Beğendim · Beğenmedim · Geç), as the film page's. Nothing is kept for Geç.
     */
    private fun showLikedScreen(key: String) {
        val m = ui.match
        val w = ui.wrap
        val box = android.widget.FrameLayout(this)
        box.setBackgroundColor(Color.BLACK)
        box.clipChildren = false
        val picture = ImageView(this)
        picture.scaleType = ImageView.ScaleType.CENTER_CROP
        picture.alpha = 0f
        box.addView(picture, ui.fl(m, m))
        Fx.grade(picture)
        // As a finished season's page ([SeasonDone]).
        val shade = Shade(this, Shades.DONE)
        box.addView(shade, ui.fl(m, m))
        val col = ui.vbox()
        col.clipChildren = false
        col.clipToPadding = false
        col.addView(ui.label("FİLM BİTTİ"))
        val title = ui.text(film.title, 80, C.TEXT, 800)
        title.letterSpacing = -0.025f
        title.maxLines = 2
        title.maxWidth = ui.u(1000)
        title.ellipsize = TextUtils.TruncateAt.END
        title.setShadowLayer(ui.uf(30), 0f, ui.uf(4), Color.argb(130, 0, 0, 0))
        HomeLook.tintTitle(title, filmAccent)
        val logo = ImageView(this)
        logo.visibility = View.GONE
        col.addView(logo, ui.ll(w, w, top = 18))
        col.addView(title, ui.ll(w, w, top = 12))
        LogoName.of(this, ui, film, title, logo, LogoName.Place.PAGE)
        col.addView(ui.text("Nasıldı?", 44, C.TEXT, 700), ui.ll(w, w, top = 34))
        col.addView(ui.text("Cevabına göre bu tarz filmleri daha çok ya da daha az öneririm.", 22, C.TEXT2, 500), ui.ll(w, w, top = 10))
        val row = ui.hbox()
        row.clipChildren = false
        row.clipToPadding = false
        row.gravity = Gravity.TOP
        fun answer(label: String, icon: Int, go: () -> Unit): View {
            val b = HomeLook.round(ui, this, label, icon) { filmAccent }
            b.setOnClickListener { go() }
            row.addView(b, ui.ll(w, w, left = 8, right = 8))
            return b
        }
        val yes = answer("Beğendim", R.drawable.ic_heart_outline) {
            prefs.liked = prefs.liked + (key to film.genres)
            prefs.disliked = prefs.disliked - key
            Glass.toast(this, "Buna benzeyen filmleri daha çok önereceğim")
            finish()
        }
        answer("Beğenmedim", R.drawable.ic_not) {
            Leave.not(prefs, film)
            prefs.liked = prefs.liked - key
            Glass.toast(this, "Bu tarz filmleri daha az önereceğim")
            finish()
        }
        answer("Geç", R.drawable.ic_next) { finish() }
        col.addView(row, ui.ll(w, w, left = -8, top = 44))
        val lp = ui.fl(w, w, Gravity.CENTER_VERTICAL or Gravity.START)
        lp.leftMargin = ui.u(110)
        box.addView(col, lp)
        val wide = resources.displayMetrics.widthPixels
        Img.load(this, Img.backdropSize(wide), film.backdrop, wide, picture) { ok ->
            if (!ok) return@load
            picture.animate().alpha(1f).setDuration(600).start()
            // Also while it still fades in over its placeholder (the colour was lost then).
            val bmp = Img.bitmapOf(picture) ?: return@load
            // Off the main thread: the picture's colour, and how bright it is behind the words.
            Thread {
                val c = Fx.accent(bmp)
                val need = shade.need(bmp)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    shade.suit(need, if (Fx.lite) 0 else 700)
                    if (c != 0) {
                        filmAccent = c
                        HomeLook.tintTitle(title, c)
                    }
                }
            }.start()
        }
        // The page under it takes no keys while this is up.
        root.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        (window.decorView.findViewById<ViewGroup>(android.R.id.content)).addView(box, ui.fl(m, m))
        likedScreen = box
        box.alpha = 0f
        box.animate().alpha(1f).setDuration(if (Fx.lite) 0L else 360L).start()
        yes.post { yes.requestFocus() }
    }

    // ---------- The source list ----------

    /**
     * One quiet line under the title: what the sources offer (4K, Full HD, HDR, dubbing, Atmos), only
     * what there is. The count is in the title already; nothing technical.
     */
    private fun addSourceSummary() {
        val tags = streams.map { it.tags }
        val parts = listOf(
            tags.count { it.resolution >= 2160 } to "4K",
            tags.count { it.resolution in 1080..2159 } to "Full HD",
            tags.count { it.hdr.isNotBlank() } to "HDR",
            (if (film.turkishMade) 0 else tags.count { it.turkish == "Dublaj" }) to "Türkçe dublaj",
            tags.count { it.audio == "Atmos" } to "Atmos"
        ).filter { it.first > 0 }.joinToString("  ·  ") { "${it.first} ${it.second}" }
        if (parts.isEmpty()) return
        content.addView(TextView(this).apply {
            text = parts
            textSize = 14f
            setTextColor(Color.argb(170, 255, 255, 255))
            typeface = ui.font(600)
        }, fullWidthParams(bottom = 14))
    }

    /** The list narrowed to one kind ("dub", "sub", "4k", "hdr"); "" for all. Kept per opening of the page. */
    private var sourceFilter = ""

    private fun passesFilter(s: MediaStream, f: String = sourceFilter): Boolean = when (f) {
        "dub" -> s.tags.turkish == "Dublaj"
        "sub" -> s.tags.turkish == "Altyazılı"
        "4k" -> s.tags.resolution >= 2160
        "hdr" -> s.tags.hdr.isNotEmpty()
        else -> true
    }

    /**
     * Hepsi · Dublaj · Altyazılı · 4K · HDR as one glass capsule (as the other screens' tabs), each with
     * its count; only the kinds there are. Nothing when it would not narrow anything.
     */
    private fun addSourceFilter(usable: List<MediaStream>): Boolean {
        val kinds = listOf("" to "Hepsi", "dub" to "Dublaj", "sub" to "Altyazılı", "4k" to "4K", "hdr" to "HDR")
            .map { (k, name) -> Triple(k, name, usable.count { passesFilter(it, k) }) }
            .filter { it.first == "" || it.third > 0 && (it.first != "dub" || !film.turkishMade) }
        if (kinds.size < 2 || kinds.drop(1).all { it.third == usable.size }) {
            sourceFilter = ""
            return false
        }
        if (kinds.none { it.first == sourceFilter }) sourceFilter = ""
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = ui.glass(Color.argb(30, 255, 255, 255), 30, 2, 0.9f)
        }
        for ((k, name, count) in kinds) {
            val current = k == sourceFilter
            // The kinds as the same icon badges as the tiles (17 Aralık); "Hepsi" stays a word.
            val badge = when (k) {
                "dub" -> QualityBadges.turkish(dubbed = true, subtitled = false)
                "sub" -> QualityBadges.turkish(dubbed = false, subtitled = true)
                "4k" -> QualityBadges.screen("4K")
                "hdr" -> QualityBadges.Badge(R.drawable.ic_q_sun, "HDR", "", QualityBadges.Tint.SUN)
                else -> null
            }
            val b = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                isFocusable = true
                isClickable = true
                tag = "filter:$k"
                setPadding(dp(22), 0, dp(22), 0)
            }
            val marks = badge?.let { QualityBadges(this, ui, listOf(it), resources.displayMetrics.density, 15f) }
            if (marks != null) b.addView(marks, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) })
            val words = TextView(this).apply {
                text = if (marks != null) "$count" else "$name  ·  $count"
                textSize = 17f
                typeface = ui.font(600)
                includeFontPadding = false
            }
            b.addView(words, LinearLayout.LayoutParams(-2, -2))
            fun style(f: Boolean) {
                b.background = when {
                    f -> GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(Color.WHITE) }
                    current -> GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(Color.argb(46, 255, 255, 255)) }
                    else -> null
                }
                words.setTextColor(if (f) C.INK else if (current) Color.WHITE else Color.argb(185, 255, 255, 255))
                marks?.chosen(f)
                marks?.alpha = if (f || current) 1f else 0.8f
            }
            style(false)
            b.setOnFocusChangeListener { _, f -> style(f) }
            b.setOnClickListener {
                if (sourceFilter == k) return@setOnClickListener
                sourceFilter = k
                renderStreams()
                content.post { content.findViewWithTag<View>("filter:$k")?.requestFocus() }
            }
            bar.addView(b, LinearLayout.LayoutParams(-2, dp(46)).apply { rightMargin = dp(4) })
        }
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        line.addView(TextView(this).apply {
            text = "TÜM KAYNAKLAR"
            textSize = 12f
            letterSpacing = 0.22f
            setTextColor(Color.argb(150, 255, 255, 255))
            typeface = ui.font(700)
        }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(24) })
        line.addView(bar, LinearLayout.LayoutParams(-2, -2))
        content.addView(line, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(20) })
        return true
    }

    private fun renderStreams() {
        if (streams.isEmpty()) return
        // Sites that keep not opening go last (SourceMemory learns it from every try).
        val shaky = HashMap<String, Boolean>()
        fun unreliable(s: MediaStream) = shaky.getOrPut(sourceName(s)) { memory.unreliable(sourceName(s)) }
        val quick = HashMap<String, Boolean>()
        fun fast(s: MediaStream) = quick.getOrPut(sourceName(s)) { memory.fast(sourceName(s)) }
        val sure = HashMap<String, Boolean>()
        fun proven(s: MediaStream) = sure.getOrPut(sourceName(s)) { memory.proven(sourceName(s)) }
        // The one LeXia would start by itself: "Senin için en iyi kaynak" when its site has played here.
        bestUrl = best()?.takeIf { proven(it) }?.url
        // Picture class first (4K, Full HD, HD, the rest), so a fast site never pushes a sharper one down.
        // Turkish dubbed copies before the others (TV, 30 Kasım: "dublaj öncelikli yukarı çıksın").
        fun dub(s: MediaStream) = s.tags.turkish == "Dublaj"
        fun tier(s: MediaStream) = s.tags.resolution.let { r -> when { r >= 2160 -> 3; r >= 1080 -> 2; r >= 720 -> 1; else -> 0 } }
        val groups: Map<String, List<MediaStream>> = if (groupByProvider) {
            streams.groupBy { it.addonName.trim().ifBlank { "Diğer kaynaklar" } }
                .entries.sortedBy { (_, list) -> list.all { unreliable(it) } }
                .associateTo(LinkedHashMap()) { it.key to it.value }
        } else {
            linkedMapOf("" to streams)
        }
        updateStatus()
        val inList = content.findFocus() != null
        // On the filter while the list fills: the remote stays on it.
        val onFilter = (currentFocus?.tag as? String)?.takeIf { it.startsWith("filter:") }
        clearContent(showSourceControls = true)
        listRows(true)
        var focus: View? = null
        var firstCard: View? = null
        // On top, large: the source LeXia would start itself; the remote starts on it (TV, 29 Kasım:
        // the page opened on "Bitince uyu").
        val hero = if (streams.size < 2 || sourceFilter.isNotEmpty()) null else streams.firstOrNull { it.url == bestUrl && it.url !in failed }
            ?: streams.filter { it.url !in failed && !unreliable(it) && it.tags.troubleOn(tv).isEmpty() }
                .maxWithOrNull(compareBy<MediaStream> { dub(it) }.thenBy { tier(it) >= 2 && !heavy(it) }.thenBy { tier(it) }.thenBy { proven(it) }.thenBy { fast(it) }.thenBy { score(it) })
        if (hero != null) {
            val card = recommendedCard(hero)
            content.addView(card, fullWidthParams(top = 4, bottom = 20))
            firstCard = card
            if (hero.url == focusedUrl) focus = card
        }
        // Sources that did not open this time leave the list (TV, 30 Kasım: they stood on top);
        // only when nothing else is left do they stay, to be tried again.
        val allFailed = streams.all { it.url in failed }
        val gone = if (allFailed) 0 else streams.count { it.url in failed }
        // "TÜM KAYNAKLAR" and, on the same line, Hepsi · Dublaj · Altyazılı · 4K · HDR. What was left out is
        // not counted on the page (TV, 9 Aralık: too much writing).
        if (!addSourceFilter(streams.filter { allFailed || it.url !in failed })) {
            addSectionTitle("TÜM KAYNAKLAR  ·  ${streams.size - gone}")
            addSourceSummary()
        }

        val tr = Locale.forLanguageTag("tr-TR")
        var number = 1
        // Aynı dosya tek kart (10 Aralık): the same file found by several add-ons shows once, as the
        // best of them; the others stay behind it as silent backups ([twinOfFailed]).
        val shownFiles = HashSet<String>()
        fun fileKey(s: MediaStream) = if (s.sizeBytes > 0) "${s.sizeBytes}|${s.tags.resolution}" else null
        hero?.let { h -> fileKey(h)?.let { shownFiles.add(it) } }
        groups.forEach { (provider, all) ->
            val list = all.filter { it.url != hero?.url && (allFailed || it.url !in failed) && passesFilter(it) }
            if (list.isEmpty()) return@forEach
            val ordered = (
                if (sortByQuality) list.sortedWith(
                    compareByDescending<MediaStream> { it.tags.troubleOn(tv).isEmpty() }.thenByDescending { dub(it) }.thenByDescending { tier(it) }.thenBy { heavy(it) }
                        .thenByDescending { proven(it) }.thenByDescending { fast(it) }.thenByDescending { score(it) }
                ) else list.sortedBy { it.name.lowercase(tr) }
            )
                .sortedBy { unreliable(it) }
                .filter { s -> fileKey(s)?.let { shownFiles.add(it) } ?: true }
            if (ordered.isEmpty()) return@forEach
            val note = if (ordered.all { unreliable(it) }) "  ·  SIK AÇILMIYOR" else ""
            if (groupByProvider && groups.size > 1) addSectionTitle("$provider  ·  ${ordered.size}$note")
            // The same site's copies in one card ("PatronDortK · 8 seçenek"); OK lists them.
            val bundles = ordered.groupByTo(LinkedHashMap()) { sourceName(it).lowercase(tr) }.values.toList()
            addSourceGrid(bundles, number) { bundle, card ->
                if (firstCard == null) firstCard = card
                if (bundle.any { it.url == focusedUrl }) focus = card
            }
            number += bundles.size
        }
        if (film.isSeries) addBackToEpisodes()
        // A list that is still filling keeps the remote where it was (on its source, or on a button
        // above the list); a new list starts on its first source.
        val filterChip = onFilter?.let { content.findViewWithTag<View>(it) }
        if (filterChip != null) focusLater(filterChip)
        else if (inList || !listShown) focusLater(focus ?: firstCard)
        listShown = true
    }

    private fun addBackToEpisodes() {
        val back = action("Bölüm listesine dön").apply {
            setOnClickListener {
                cancelSearch()
                if (episodes.isEmpty()) showManualEpisodeSearch() else loadEpisodes()
            }
        }
        addButton(back, 14)
    }

    private fun showNoAddons() {
        status.text = "Henüz medya kaynağı eklenmedi."
        clearContent()
        addMessageCard(
            "LeXia'ya kaynak ekle",
            "Film ve dizilerin açılması için önce bir kaynak eklentisi gerekiyor. Adresini yazınca LeXia denetler ve hemen kullanır."
        )
        val button = action("Kaynak ekle", primary = true).apply {
            setOnClickListener {
                startActivity(Intent(this@MediaSourcePickerActivity, MediaAddonsActivity::class.java))
                overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
            }
        }
        addButton(button, 18)
        focusLater(button)
    }

    private fun showMessage(title: String, description: String) {
        status.text = ""
        clearContent()
        addMessageCard(title, description)
        val manager = action("Kaynakları yönet").apply {
            setOnClickListener {
                startActivity(Intent(this@MediaSourcePickerActivity, MediaAddonsActivity::class.java))
                overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
            }
        }
        addButton(manager, 18)
        focusLater(manager)
    }

    // ---------- What is remembered per title ----------

    /** A small map kept as one setting: title → value, the oldest titles dropped. */
    private fun remembered(name: String): String = try {
        JSONObject(sourcePrefs.getString(name, "{}") ?: "{}").optString(film.key)
    } catch (_: Exception) {
        ""
    }

    private fun remember(name: String, value: String) {
        val map = try {
            JSONObject(sourcePrefs.getString(name, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        map.remove(film.key)
        if (value.isNotBlank()) map.put(film.key, value)
        // JSONObject keeps the order things were put in: the first names are the oldest.
        val names = map.keys().asSequence().toList()
        names.take((names.size - MEMORY_SIZE).coerceAtLeast(0)).forEach { map.remove(it) }
        sourcePrefs.edit().putString(name, map.toString()).apply()
    }

    // ---------- Pieces ----------

    private fun focusLater(view: View?) {
        view?.post { if (!isFinishing) view.requestFocus() }
    }

    /**
     * The film's own picture behind the page, under a deep blue veil that keeps the cards and the
     * text readable (darker on the left and at the bottom, where the list is).
     */
    private fun withBackdrop(page: View): View {
        val frame = android.widget.FrameLayout(this).apply { setBackgroundColor(Color.rgb(8, 8, 10)) }
        val picture = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            // Softened and dimmed: a light picture no longer washes the page out (TV, 29 Kasım).
            alpha = 0.5f
        }
        frame.addView(picture, android.widget.FrameLayout.LayoutParams(-1, -1))
        // Near-black shades, warmed a little toward the film's own colour once its picture is in.
        fun shade(base: Int, alpha: Int, accent: Int) =
            Fx.blend(base, accent, if (accent == 0) 0f else 0.22f).let { Color.argb(alpha, Color.red(it), Color.green(it), Color.blue(it)) }
        val vertical = View(this)
        val horizontal = View(this)
        fun paint(accent: Int) {
            vertical.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(shade(Color.rgb(10, 10, 12), 165, accent), shade(Color.rgb(10, 10, 12), 215, accent), shade(Color.rgb(6, 6, 8), 250, accent))
            )
            horizontal.background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(shade(Color.rgb(6, 6, 8), 225, accent), shade(Color.rgb(10, 10, 12), 120, accent), shade(Color.rgb(6, 6, 8), 90, accent))
            )
        }
        paint(0)
        frame.addView(vertical, android.widget.FrameLayout.LayoutParams(-1, -1))
        frame.addView(horizontal, android.widget.FrameLayout.LayoutParams(-1, -1))
        frame.addView(page, android.widget.FrameLayout.LayoutParams(-1, -1))
        backdropLoading = film.backdrop
        // The film page's own picture, already here (until 25 Aralık another size of it was downloaded for this page).
        val width = resources.displayMetrics.widthPixels
        Img.load(this, Img.backdropSize(width), film.backdrop, width, picture, opaque = false) { ok ->
            val bmp = if (ok) Img.bitmapOf(picture) else null
            // The recommended card waiting for this same picture takes it as it is (no second copy).
            if (backdropLoading == film.backdrop) backdropLoading = ""
            cardWaiting?.let { (path, thumb) ->
                cardWaiting = null
                if (path != film.backdrop) return@let
                if (bmp != null) thumb.setImageBitmap(bmp) else Img.load(this, "w500", path, dp(176), thumb, opaque = false)
            }
            // Melted on a thread: on the main thread it held up the page's first moves.
            if (bmp != null) Thread {
                val soft = Fx.blurred(bmp, scale = 6, passes = 2) ?: return@Thread
                runOnUiThread { if (!isFinishing && !isDestroyed && backdropLoading.isEmpty()) picture.setImageBitmap(soft) }
            }.start()
            val c = bmp?.let { Fx.accent(it) } ?: 0
            if (c != 0) {
                paint(c)
                filmAccent = c
                headTitle?.let { if (it.visibility == View.VISIBLE) HomeLook.tintTitle(it, c) }
            }
        }
        return frame
    }

    /**
     * The site the source comes from: "Vidmody - 1080p" becomes "Vidmody" (the quality is on the
     * line under it); a name that is only the film's own ("Kurtuluş Projesi - 1080p") gives way to
     * the provider's name.
     */
    /** The film's own colour, read from its picture; the player takes it too. */
    private var filmAccent = 0

    /** The page's backdrop while it is on its way (withBackdrop), and the recommended card waiting for it. */
    private var backdropLoading = ""
    private var cardWaiting: Pair<String, ImageView>? = null
    /** The name at the top (when there is no logo), in the film's light. */
    private var headTitle: TextView? = null

    /** For the credits: a scene in them (TMDB) and films to offer ("Bunu sevdiysen"). */
    @Volatile private var creditsScene = 0
    @Volatile private var suggested: List<Pick> = emptyList()

    private fun loadCredits() {
        if (film.isSeries) return
        val f = film
        val watched = prefs.watched
        worker.execute {
            creditsScene = try { TmdbDiscover.creditsScene(f) } catch (_: Exception) { 0 }
            val own = f.similar.filter { it.poster.isNotBlank() && !it.isSeries && it.key !in watched }
            val more = if (own.size >= 3) emptyList() else try {
                TmdbDiscover.similar(f).filter { it.poster.isNotBlank() && it.key !in watched }
            } catch (_: Exception) { emptyList() }
            suggested = (own + more).distinctBy { it.title }.take(3)
            // A film that started before this was ready ("Devam et", favourite source) still gets it.
            runOnUiThread { if (playing != null) publishCredits() }
        }
    }

    private fun publishCredits() {
        com.nuvio.tv.LeXiaCinema.creditsScene = if (film.isSeries) 0 else creditsScene
        com.nuvio.tv.LeXiaCinema.suggestions = if (film.isSeries) emptyList() else suggested.mapNotNull { p ->
            p.poster.takeIf { it.isNotBlank() }
                ?.let { if (it.startsWith("http")) it else "https://image.tmdb.org/t/p/w342$it" }
                ?.let {
                    // A wide scene card: the film's picture, and its year · genre · IMDb under the name.
                    val line = listOf(p.year, p.genreWords(1),
                        if (p.imdb > 0) String.format(Locale("tr", "TR"), "IMDb %.1f", p.imdb) else "").filter { x -> x.isNotBlank() }.joinToString(" · ")
                    val scene = p.backdrop.takeIf { b -> b.isNotBlank() }?.let { b -> if (b.startsWith("http")) b else "https://image.tmdb.org/t/p/w780$b" }.orEmpty()
                    com.nuvio.tv.LeXiaCinema.Suggestion(p.title, it, line, scene)
                }
        }
    }

    /** Worked out once per source (the list sorts and draws asks it many times per source). */
    private val sourceNames = java.util.IdentityHashMap<MediaStream, String>()

    private fun sourceName(stream: MediaStream): String =
        synchronized(sourceNames) { sourceNames[stream] } ?: workOutSourceName(stream).also { synchronized(sourceNames) { sourceNames[stream] = it } }

    private fun workOutSourceName(stream: MediaStream): String = siteName(stream, film.title)

    /** A site as this page compares it. */
    private fun siteOf(stream: MediaStream): String = sourceName(stream).trim().lowercase()

    /** It has the sound LeXia starts with ([dubFirst]). */
    private fun rightSound(stream: MediaStream): Boolean = (stream.tags.turkish == "Dublaj") == dubFirst && !stream.tags.otherDub

    /** "Devam et" stalled there last time, or it has been failing lately ([troubledSite]). */
    private fun gaveTrouble(stream: MediaStream): Boolean = troubledSite.isNotEmpty() && siteOf(stream) == troubledSite

    /** The sites the owner has put away ("Bu siteyi önerme"), as [siteKey] names them. */
    private fun sitesOff(): Set<String> = prefs.sitesOff.mapTo(HashSet()) { it.trim().lowercase(Locale.forLanguageTag("tr-TR")) }

    /** A site as "Bu siteyi önerme" keeps it: its name on this page, lower-case. */
    private fun siteKey(stream: MediaStream): String = sourceName(stream).trim().lowercase(Locale.forLanguageTag("tr-TR"))

    /**
     * OK held on a source: "Bu siteyi önerme". The site's sources leave the list now and are not
     * offered again, on any film (LeXia does not start them by itself either); Ayarlar › Oynatma ›
     * Önerilmeyen siteler brings it back.
     */
    private fun askSiteOff(stream: MediaStream) {
        val name = sourceName(stream).trim()
        if (name.isEmpty()) return
        Dialogs.confirm(this, "Bu siteyi önerme",
            "$name bir daha kaynak olarak önerilmez, kendiliğinden de açılmaz. Ayarlar › Oynatma › Önerilmeyen siteler'den geri getirebilirsin.") {
            val key = siteKey(stream)
            prefs.sitesOff = prefs.sitesOff + name
            val gone = streams.filter { siteKey(it) == key }
            streams = streams - gone.toSet()
            if (bestUrl != null && gone.any { it.url == bestUrl }) bestUrl = null
            Glass.toast(this, "$name artık önerilmeyecek")
            if (streams.isEmpty()) {
                clearContent()
                status.text = "Önerilen kaynak kalmadı  ·  Ayarlar › Oynatma'dan siteleri geri getirebilirsin"
            } else renderStreams()
        }
    }

    /** "Türkçe Dublaj", "Orijinal + Altyazı", "Orijinal": what one hears. */
    private fun soundOf(stream: MediaStream): String = when (val heard = heardOf(stream)) {
        "Dublaj" -> "Türkçe Dublaj"
        "Altyazılı" -> "Orijinal + Altyazı"
        else -> heard
    }

    /** "Dublaj", "Altyazılı", "Orijinal", "Yabancı dublaj"; "Türkçe" for a film made in Turkey. */
    private fun heardOf(stream: MediaStream): String = stream.tags.heard(stream.subtitles.isNotEmpty(), film.turkishMade)

    /** "Türkçe Dublaj · 1080p", "Orijinal + Altyazı · 4K HDR": what one hears and sees. */
    private fun sourceLine(stream: MediaStream): String {
        val tags = stream.tags
        val sound = soundOf(stream)
        val picture = listOf(tags.resolutionName, tags.hdr).filter { it.isNotBlank() }.joinToString(" ")
        return listOf(sound, picture).filter { it.isNotBlank() }.joinToString("  ·  ")
    }

    /** Sources six to a row, as coloured tiles. */
    private fun addSourceGrid(list: List<List<MediaStream>>, firstNumber: Int, onCard: (List<MediaStream>, View) -> Unit) {
        list.chunked(GRID_COLUMNS).forEachIndexed { rowIndex, chunk ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            for (i in 0 until GRID_COLUMNS) {
                val stream = chunk.getOrNull(i)
                val params = LinearLayout.LayoutParams(0, dp(120), 1f).apply {
                    if (i > 0) leftMargin = dp(12)
                }
                if (stream == null) {
                    row.addView(View(this), params)
                    continue
                }
                val card = sourceTile(stream, firstNumber + rowIndex * GRID_COLUMNS + i)
                row.addView(card, params)
                onCard(stream, card)
            }
            content.addView(row, fullWidthParams(bottom = 16))
        }
    }

    /** What this TV learnt of the site, as a short badge: "★ Senin için", "✓ Sorunsuz", "⚡ Hızlı". */
    private fun memoryBadge(stream: MediaStream): String? {
        val name = sourceName(stream)
        return when {
            stream.url == bestUrl -> "★ Senin için"
            memory.proven(name) && memory.fast(name) -> "✓ Sorunsuz  ·  Hızlı"
            memory.proven(name) -> "✓ Sorunsuz"
            memory.steady(name) -> "✓ Takılmadan"
            memory.fast(name) -> "⚡ Hızlı"
            else -> null
        }
    }

    /**
     * Why LeXia would start [stream] by itself, in at most two plain reasons, what this TV saw first
     * ("Daha önce sorunsuz oynadı · Takılmadan oynuyor"); empty when nothing speaks for it.
     */
    private fun whyChosen(stream: MediaStream, badges: Boolean = false): String {
        val name = sourceName(stream)
        val turkishSub = stream.tags.turkish == "Altyazılı" ||
            stream.subtitles.any { Lang.code(it.language).ifBlank { Lang.code(it.label) } == "tr" }
        return listOfNotNull(
            "Daha önce sorunsuz oynadı".takeIf { memory.proven(name) },
            "Takılmadan oynuyor".takeIf { memory.steady(name) },
            "Hızlı açılıyor".takeIf { memory.fast(name) },
            // Shown as badges beside it already ("TR DUBLAJ", "4K UHD"): not written again.
            "Türkçe dublaj".takeIf { !badges && !film.turkishMade && stream.tags.turkish == "Dublaj" },
            "Türkçe altyazı".takeIf { !badges && stream.tags.turkish != "Dublaj" && turkishSub },
            "Yüksek kalite".takeIf { !badges && honestTier(stream) >= 3 }
        ).take(2).joinToString("  ·  ")
    }

    /** The same site's copies: OK lets one choose among them. */
    private fun chooseCopy(bundle: List<MediaStream>) {
        // Each copy: what one hears, then its icon badges; no size (TV, 17 Aralık: "GB görünmesine
        // gerek yok"). On the right only a warning, when there is one.
        val rows = bundle.map { s ->
            heardOf(s) to listOf(s.tags.troubleOn(tv), failed[s.url].orEmpty(), if (heavy(s)) LineFit.HEAVY else "").filter { it.isNotBlank() }.joinToString("  ·  ")
        }
        val marks = bundle.map { s -> listOfNotNull(QualityBadges.picture(s.tags)) + QualityBadges.rest(s.tags, tv) }
        Dialogs.list(this, sourceName(bundle[0]), rows, "${bundle.size} seçenek", R.drawable.ic_play, badges = { marks[it] }) { i ->
            val stream = bundle.getOrNull(i) ?: return@list
            remember("choices", signature(stream))
            byHand = true
            play(stream)
        }
    }

    /**
     * A source as a coloured tile (the user's drawing, 4 Aralık): the picture's quality large on top,
     * the site under it, what one hears below. 4K gold, 1080p violet, the rest dark glass. Chosen,
     * the tile keeps its colour, takes a white rim and grows. What this TV learnt of the site
     * (★ ✓ ⚡) and HDR are small marks in the top right corner.
     */
    private fun sourceTile(bundle: List<MediaStream>, number: Int): View {
        val stream = bundle[0]
        val broken = bundle.all { it.url in failed }
        val res = stream.tags.resolution
        val tier = when {
            broken -> 0
            res >= 2160 -> 2
            res >= 1080 -> 1
            else -> 0
        }
        val radius = dp(18).toFloat()
        // Dark glass for every source (TV, 9 Aralık: the purple and yellow plates looked cheap); the
        // picture class is in the words. Chosen: the white plate with dark text, as everywhere.
        fun look(focused: Boolean) = GradientDrawable().apply {
            cornerRadius = radius
            if (focused) setColor(Color.WHITE)
            else {
                setColor(Color.argb(150, 20, 20, 26))
                setStroke(dp(1), if (tier == 2) Color.argb(110, 242, 201, 76) else Color.argb(40, 255, 255, 255))
            }
        }
        val tile = FrameLayout(this).apply {
            background = look(false)
            isFocusable = true
            isClickable = true
            alpha = if (broken) 0.5f else 1f
            tag = stream.url
            clipToOutline = false
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(14), dp(8))
        }
        val site = sourceName(stream).ifBlank { "Kaynak $number" }
        val trouble = stream.tags.troubleOn(tv)
        // The picture class as a large icon badge ("4K UHD"), the rest small under it (17 Aralık);
        // unknown picture class: nothing written (no "Kalite ?"), the site's name leads.
        val density = resources.displayMetrics.density
        val quality = QualityBadges(this, ui, listOfNotNull(QualityBadges.picture(stream.tags)), density, 17f)
        val extras = QualityBadges(this, ui, QualityBadges.rest(stream.tags, tv), density, 9.5f, gap = 6f)
        val name = TextView(this).apply {
            text = site
            textSize = 16f
            setTextColor(Color.argb(225, 255, 255, 255))
            typeface = ui.font(700)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
        }
        val sound = heardOf(stream)
        val warn = when {
            broken -> failed[stream.url] ?: "Oynatılamadı"
            trouble.isNotEmpty() -> trouble
            memory.unreliable(site) -> "Sık açılmıyor"
            memory.penalized(site) -> "Bir süre denenmiyor"
            memory.shaky(site) -> "Sık takılıyor"
            heavy(stream) -> LineFit.HEAVY
            else -> ""
        }
        val line = TextView(this).apply {
            // No size here (TV, 17 Aralık: "GB yazmaya gerek yok"); a site's copies list it.
            text = if (warn.isEmpty()) TileWords.heard(sound, bundle.size) else TileWords.warning(warn)
            textSize = 12f
            setTextColor(if (warn.isNotEmpty()) Color.parseColor("#FFB4A0") else Color.argb(160, 255, 255, 255))
            typeface = ui.font(500)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, dp(2))
        }
        // The quality and, on its right, the small marks: they share the line, never cover each other.
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(quality, LinearLayout.LayoutParams(0, -2, 1f))
        if (quality.isEmpty) quality.visibility = View.GONE
        column.addView(top, LinearLayout.LayoutParams(-1, -2))
        // Four lines in one tile (TV: the last one ran out of the tile): little room between them.
        if (!extras.isEmpty) {
            column.addView(extras, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            name.setPadding(0, dp(1), 0, 0)
        }
        name.includeFontPadding = false
        column.addView(name)
        column.addView(line)
        tile.addView(column, FrameLayout.LayoutParams(-1, -1))

        // Small mark beside the quality: what this TV learnt of the site (HDR is a badge now).
        val learnt = if (broken || warn.isNotEmpty()) "" else when {
            stream.url == bestUrl -> "★"
            memory.proven(site) && memory.fast(site) -> "✓⚡"
            memory.proven(site) -> "✓"
            memory.fast(site) -> "⚡"
            else -> ""
        }
        val marks = listOf(learnt).filter { it.isNotBlank() }
        if (marks.isNotEmpty()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (m in marks) {
                row.addView(TextView(this).apply {
                    text = m
                    textSize = 10f
                    typeface = ui.font(800)
                    setTextColor(Color.WHITE)
                    setPadding(dp(6), dp(1), dp(6), dp(2))
                    background = GradientDrawable().apply { cornerRadius = dp(7).toFloat(); setColor(Color.argb(70, 0, 0, 0)) }
                }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(4) })
            }
            top.addView(row, LinearLayout.LayoutParams(-2, -2))
        }

        tile.setOnLongClickListener { askSiteOff(stream); true }
        tile.setOnClickListener {
            if (bundle.size > 1) {
                chooseCopy(bundle)
                return@setOnClickListener
            }
            remember("choices", signature(stream))
            byHand = true
            play(stream)
        }
        tile.setOnFocusChangeListener { view, focused ->
            view.background = look(focused)
            ink(view, focused)
            // On white, the badges' colours and the warning red are too pale: dark ones ([ink] skips badges).
            quality.chosen(focused)
            extras.chosen(focused)
            if (warn.isNotEmpty()) line.setTextColor(if (focused) Color.parseColor("#B3261E") else Color.parseColor("#FFB4A0"))
            grow(view, focused, 1.06f)
            if (focused) focusedUrl = stream.url
        }
        return tile
    }

    /**
     * "Senin için en iyi kaynak" (as the approved drawing): the film's picture small on the left,
     * what one hears and sees large, what this TV learnt of the site under it, and "Oynat" filled
     * with the film's colour on the right. Chosen, the rim turns white and Oynat glows, as İzle does.
     */
    private fun recommendedCard(stream: MediaStream): View {
        val radius = dp(22).toFloat()
        val rim = if (filmAccent != 0) Color.argb(150, Color.red(filmAccent), Color.green(filmAccent), Color.blue(filmAccent)) else Color.argb(60, 255, 255, 255)
        fun look(focused: Boolean) = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                if (filmAccent != 0) Fx.blend(filmAccent, Color.BLACK, 0.55f).let { Color.argb(150, Color.red(it), Color.green(it), Color.blue(it)) }
                else Color.argb(60, 255, 255, 255),
                Color.argb(70, 12, 14, 20)
            )
        ).apply {
            cornerRadius = radius
            setStroke(dp(if (focused) 3 else 2), if (focused) Color.argb(235, 255, 255, 255) else rim)
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(20), dp(12))
            background = look(false)
            isFocusable = true
            isClickable = true
            clipChildren = false
            clipToPadding = false
            tag = stream.url
        }
        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(Color.argb(50, 255, 255, 255)) }
            clipToOutline = true
        }
        card.addView(thumb, LinearLayout.LayoutParams(dp(128), dp(72)))
        // The page's own picture behind it, the very one already decoded (nothing downloaded again);
        // a film without one shows its poster, small (w500: a big poster for a small card is waste; w300 was stretched).
        val back = film.backdrop
        if (back.isNotBlank()) {
            val have = Img.cached(Img.backdrop(back, resources.displayMetrics.widthPixels), dp(176))
            when {
                have != null -> thumb.setImageBitmap(have)
                backdropLoading == back -> cardWaiting = back to thumb
                else -> Img.load(this, "w500", back, dp(176), thumb, opaque = false)
            }
        } else if (film.poster.isNotBlank()) Img.load(this, "w500", film.poster, dp(176), thumb, opaque = false)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // "LeXia Referans" (21 Aralık): nothing left to wish for on this TV; gold, as the 4K badge.
        val site = sourceName(stream)
        val reference = !heavy(stream) && Reference.earns(stream.tags, tv, memory.proven(site), memory.fast(site), memory.unreliable(site))
        col.addView(TextView(this).apply {
            text = if (reference) "LEXIA REFERANS  ·  BU TV'DE EN İYİSİ" else "SENİN İÇİN EN İYİ KAYNAK"
            textSize = 12f
            letterSpacing = 0.22f
            setTextColor(
                if (reference) QualityBadges.Tint.GOLD.idle
                else if (filmAccent != 0) Fx.blend(filmAccent, Color.WHITE, 0.35f) else Color.argb(165, 255, 255, 255)
            )
            typeface = ui.font(700)
            if (reference) setCompoundDrawablesRelative(
                context.getDrawable(R.drawable.ic_q_seal)?.mutate()?.apply {
                    setTint(QualityBadges.Tint.GOLD.idle); setBounds(0, 0, dp(15), dp(15))
                }, null, null, null
            )
            compoundDrawablePadding = dp(8)
        })
        // What one sees and hears as icon badges (17 Aralık); the words only when no badge is known.
        val t = stream.tags
        val turkishSub = t.turkish == "Altyazılı" ||
            stream.subtitles.any { Lang.code(it.language).ifBlank { Lang.code(it.label) } == "tr" }
        val badges = QualityBadges(
            this, ui,
            listOfNotNull(
                QualityBadges.picture(t), QualityBadges.disc(t), QualityBadges.hdr(t, tv), QualityBadges.sound(t, tv),
                QualityBadges.codec(t, tv), QualityBadges.bits(t), QualityBadges.turkish(t.turkish == "Dublaj" && !film.turkishMade, turkishSub)
            ),
            resources.displayMetrics.density, 14f, gap = 14f
        )
        if (!badges.isEmpty) col.addView(badges, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(2) })
        else col.addView(TextView(this).apply {
            text = sourceLine(stream)
            textSize = 22f
            setTextColor(Color.WHITE)
            typeface = ui.font(800)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
        })
        col.addView(TextView(this).apply {
            // Why this one (the reasons LeXia chose it), then the site (no size: 17 Aralık).
            val why = whyChosen(stream, badges = !badges.isEmpty).takeIf { it.isNotBlank() }?.let { "★ $it" }
            text = listOfNotNull(LineFit.HEAVY.takeIf { heavy(stream) } ?: why ?: memoryBadge(stream), sourceName(stream)).joinToString("  ·  ")
            textSize = 16f
            setTextColor(Color.argb(195, 255, 255, 255))
            typeface = ui.font(500)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
        })
        card.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(26); rightMargin = dp(20) })
        // "Oynat": the card takes the remote; the button only shows what a press does.
        val play = HomeLook.play(ui, this, "Oynat") { filmAccent }.apply {
            isFocusable = false
            isClickable = false
            onFocusChangeListener = null
        }
        card.addView(play, LinearLayout.LayoutParams(-2, ui.u(62)))
        card.setOnLongClickListener { askSiteOff(stream); true }
        card.setOnClickListener {
            remember("choices", signature(stream))
            byHand = true
            play(stream)
        }
        card.setOnFocusChangeListener { view, focused ->
            view.background = look(focused)
            HomeLook.stylePlay(ui, play, filmAccent, focused)
            ui.lift(play, focused, D.GROW_CARD, 26)
            if (focused && !Fx.held) play.post { Fx.shine(play, ui.uf(38)) }
            grow(view, focused, 1.02f)
            if (focused) focusedUrl = stream.url
        }
        return card
    }

    private fun addSectionTitle(title: String) {
        content.addView(TextView(this).apply {
            text = title
            textSize = 12f
            letterSpacing = 0.22f
            setTextColor(Color.argb(140, 255, 255, 255))
            typeface = ui.font(700)
            setPadding(0, dp(4), 0, dp(12))
        })
    }

    private fun addMessageCard(title: String, description: String) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(26), dp(24), dp(26), dp(24))
            // Sinematik evren: a bad moment still in the film's world: its colour glows in from the
            // left of the glass, the film's name above in its light, the words in its colour.
            val glow = if (filmAccent != 0) filmAccent else Color.rgb(160, 140, 255)
            background = android.graphics.drawable.LayerDrawable(arrayOf(
                panelBackground(),
                GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(
                    Color.argb(70, Color.red(glow), Color.green(glow), Color.blue(glow)), Color.TRANSPARENT
                )).apply { cornerRadius = dp(18).toFloat() }
            ))
        }
        card.addView(TextView(this).apply {
            text = film.title
            textSize = 12.5f
            letterSpacing = 0.22f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(if (filmAccent != 0) Fx.blend(filmAccent, Color.WHITE, 0.35f) else Color.argb(150, 255, 255, 255))
            typeface = ui.font(700)
            setPadding(0, 0, 0, dp(8))
        })
        card.addView(TextView(this).apply {
            text = title
            textSize = 24f
            setTextColor(Color.WHITE)
            typeface = ui.font(700)
            HomeLook.tintTitle(this, filmAccent)
        })
        card.addView(TextView(this).apply {
            text = description
            textSize = 16f
            typeface = ui.font(400)
            setTextColor(Color.argb(170, 255, 255, 255))
            setLineSpacing(0f, 1.2f)
            setPadding(0, dp(8), 0, 0)
        })
        content.addView(card, fullWidthParams())
        if (!Fx.lite) {
            card.alpha = 0f
            card.translationY = dp(14).toFloat()
            card.animate().alpha(1f).translationY(0f).setDuration(D.SLOW).setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
        }
    }

    private fun badge(label: String, strong: Boolean): TextView = TextView(this).apply {
        text = label
        textSize = 11.5f
        typeface = ui.font(700)
        letterSpacing = 0.04f
        setTextColor(if (strong) C.INK else Color.argb(215, 255, 255, 255))
        setPadding(dp(8), dp(3), dp(8), dp(3))
        background = GradientDrawable().apply {
            cornerRadius = dp(6).toFloat()
            setColor(if (strong) Color.argb(230, 255, 255, 255) else Color.argb(38, 255, 255, 255))
        }
    }

    private fun addCard(
        title: String,
        description: String,
        actionLabel: String,
        badges: List<String> = emptyList(),
        dim: Boolean = false,
        onClick: () -> Unit
    ): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(15), dp(20), dp(15))
            background = panelBackground()
            isFocusable = true
            isClickable = true
            alpha = if (dim) 0.55f else 1f
            setOnClickListener { onClick() }
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 19f
            setTextColor(Color.WHITE)
            typeface = ui.font(700)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (badges.isNotEmpty()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(7), 0, 0)
            }
            badges.take(8).forEachIndexed { i, label ->
                row.addView(badge(label, strong = i == 0), LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
            }
            texts.addView(row)
        }
        if (description.isNotBlank()) {
            texts.addView(TextView(this).apply {
                text = description
                textSize = 14f
                setTextColor(Color.argb(150, 255, 255, 255))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(6), 0, 0)
            })
        }
        card.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(TextView(this).apply {
            text = actionLabel
            textSize = 13f
            setTextColor(Color.argb(185, 255, 255, 255))
            typeface = ui.font(700)
            gravity = Gravity.CENTER
            setPadding(dp(16), 0, 0, 0)
        })
        card.setOnFocusChangeListener { view, focused ->
            view.background = if (focused) focusedBackground() else panelBackground()
            ink(view, focused)
            grow(view, focused, 1.015f)
            if (focused) (view.tag as? String)?.let { focusedUrl = it }
        }
        content.addView(card, fullWidthParams(bottom = 10))
        return card
    }

    private fun action(label: String, primary: Boolean = false): TextView = TextView(this).apply {
        text = label
        textSize = 15f
        typeface = ui.font(500)
        gravity = Gravity.CENTER
        isFocusable = true
        isClickable = true
        setTextColor(Color.WHITE)
        setPadding(dp(22), dp(12), dp(22), dp(12))
        val idle = GradientDrawable().apply {
            cornerRadius = dp(26).toFloat()
            setColor(if (primary) Color.argb(64, 255, 255, 255) else Color.argb(30, 255, 255, 255))
            setStroke(dp(1), Color.argb(if (primary) 90 else 34, 255, 255, 255))
        }
        // Focused: white with dark text, so the selected button is unmistakable from the sofa.
        val focusedLook = GradientDrawable().apply {
            cornerRadius = dp(26).toFloat()
            setColor(Color.WHITE)
        }
        background = idle
        setOnFocusChangeListener { view, focused ->
            view.background = if (focused) focusedLook else idle
            (view as TextView).setTextColor(if (focused) C.INK else Color.WHITE)
            grow(view, focused, 1.06f)
        }
    }

    /** Dark glass over the film's picture, like the rest of LeXia. */
    private fun panelBackground() = GradientDrawable().apply {
        cornerRadius = dp(18).toFloat()
        setColor(Color.argb(130, 22, 22, 26))
        setStroke(dp(1), Color.argb(38, 255, 255, 255))
    }

    /** Selected: a white plate with dark text, as everywhere else. */
    private fun focusedBackground() = GradientDrawable().apply {
        cornerRadius = dp(18).toFloat()
        setColor(Color.WHITE)
    }

    /** The film's own colour, lightened for text and bars; soft white until its picture is in. */
    private fun hue(): Int =
        if (filmAccent != 0) Fx.blend(filmAccent, Color.WHITE, 0.35f) else Color.argb(200, 255, 255, 255)

    /** Idle colours of texts on a card, to put back when it loses the white plate. */
    private val idleInk = java.util.WeakHashMap<TextView, Int>()

    /** On the white plate every text of [card] turns dark; badges keep their own look. */
    private fun ink(card: View, focused: Boolean) {
        if (card !is android.view.ViewGroup) return
        for (i in 0 until card.childCount) {
            val c = card.getChildAt(i)
            if (c is QualityBadges) {
                c.chosen(focused)
            } else if (c is TextView && c.background == null) {
                if (focused) {
                    val idle = idleInk.getOrPut(c) { c.currentTextColor }
                    // The card's main word (white, or nearly) in full ink, the rest a little lighter.
                    c.setTextColor(if (Color.alpha(idle) >= 220 && idle or (0xFF shl 24) == Color.WHITE) C.INK else Color.argb(175, 11, 11, 13))
                } else {
                    idleInk[c]?.let { c.setTextColor(it) }
                }
            } else if (c is android.view.ViewGroup) {
                ink(c, focused)
            }
        }
    }

    /** A focused card grows a little on its spring; back to size when it is left. */
    private fun grow(v: View, focused: Boolean, scale: Float) =
        Motion.to(v, Motion.GROW, if (focused) D.grow(scale) else 1f)

    /** A button of its own under a message: as wide as its words, a pill like LeXia's others. */
    private fun addButton(button: View, top: Int) {
        // It grows away from the page's left edge, where it would be cut.
        button.pivotX = 0f
        content.addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) })
    }

    private fun fullWidthParams(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            if (top > 0) topMargin = dp(top)
            if (bottom > 0) bottomMargin = dp(bottom)
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
