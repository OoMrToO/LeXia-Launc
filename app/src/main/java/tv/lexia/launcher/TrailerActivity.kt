package tv.lexia.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C as MediaC
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import java.util.concurrent.Executors

/**
 * A trailer inside LeXia, full screen, run with the remote. Two players, tried in this order:
 *
 *  1. LeXia's own player on the trailer's streams ([YouTubeStreams]): nothing of YouTube's page on
 *     screen. Unofficial, so it can stop working when YouTube changes something
 *     (Ayarlar › Oynatma ve Takip › "Fragmanlar YouTube çerçevesi olmadan oynasın").
 *  2. YouTube's own embedded player in a web view, whenever the first finds nothing, is too slow
 *     or fails while playing; the trailer carries on from where it was.
 *
 * When neither plays (the studio turned embedding off, no web view), the YouTube app opens.
 * Can be switched off in Ayarlar › Filmler › "Fragmanlar LeXia'da oynasın".
 */
@OptIn(UnstableApi::class)
class TrailerActivity : Activity() {

    companion object {
        /** How long into a trailer the film's sources start being looked for (the trailer loads first). */
        private const val SOURCES_AFTER_MS = 12_000L
        /** Where the subtitles sit with the controls away: a little above the bottom edge. */
        private const val SUBTITLE_LOW = 0.09f
        /** How strongly the film's colours glow around a wide trailer. */
        private const val GLOW_ALPHA = 0.45f
        /** How bright the film's picture stays while its trailer loads: the hall is dark already, and its logo stands out. */
        private const val STILL_ALPHA = 0.5f
        /** The options stand this much lower than they are laid out (design points): over the bar with no hole between. */
        private const val TRAY_REST = 50
        private const val STORY_WIDE = 1050
        /** The end card's words. */
        private const val END_WIDE = 900
        /** The film's logo is loaded this wide: its largest place, in the middle of the screen. */
        private const val LOGO_WIDE = 780
        /** How long the last sound takes to go down when a trailer is cut before the channel's own card. */
        private const val END_FADE_MS = 350L
        private val TR = java.util.Locale("tr", "TR")
        private const val EXTRA_ID = "id"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_LIST = "list"
        private const val EXTRA_TITLES = "titles"

        /** LeXia's own player failed this many times in a row; after two it rests for half an hour. */
        private var nativeFailures = 0
        private var nativeOffUntil = 0L

        /** The films of the trailers being opened (same order), for the menu and the end card; read once. */
        private var pendingFilms: List<Pick> = emptyList()

        /** Opens the trailer of [p], with its film known (Listeme ekle, Çıkınca haber ver, Detaylar). */
        /**
         * The film's trailer (the dubbed one first). [at] is a trailer already playing behind the
         * page (its key and second): it carries on from there instead of starting again. [on]: the
         * picture that fills the screen already ([Passage.trailer]).
         */
        fun open(a: Activity, p: Pick, at: Pair<String, Int>? = null, on: android.graphics.Bitmap? = null) {
            pendingFilms = listOf(p)
            val key = at?.first?.takeIf { ID.matches(it) } ?: bestTrailer(p)
            carriedFrom = if (at != null && at.first == key) at.second else 0
            pendingPicture = on
            // The one that was playing goes on: not another trailer of the film from the same second.
            pendingChosen = at != null
            open(a, key, p.title)
        }

        /** The picture the page being opened stands on ([Passage.trailer]); read once. */
        private var pendingPicture: android.graphics.Bitmap? = null

        /** The page being opened plays a trailer chosen as it is: not changed for the film's Turkish one. */
        private var pendingChosen = false

        /** The page being opened is for this one, a coming episode's trailer ([openEpisode]); read once. */
        private var pendingEpisode = ""

        /** Opens [t], the trailer of [p]'s coming episode; the series' own trailers stay in its "Fragmanlar" menu. */
        internal fun openEpisode(a: Activity, p: Pick, t: EpisodeTrailers.Found) {
            val mine = ++finding
            Thread {
                val film = try { EpisodeTrailers.film(p, t).also { EpisodeTrailers.watched(a, t.video) } } catch (_: Exception) { p }
                a.runOnUiThread {
                    if (mine != finding || left(a)) return@runOnUiThread
                    pendingFilms = listOf(film)
                    carriedFrom = 0
                    pendingChosen = true
                    pendingEpisode = t.video
                    open(a, t.video, p.title)
                    if (!Prefs(a).trailerInApp) { pendingChosen = false; pendingEpisode = "" }
                }
            }.apply { isDaemon = true }.start()
        }

        /** The last film asked for with [find]: an older answer opens nothing. */
        private var finding = 0

        /**
         * As [open], for a title that may have come without its trailer (Keşfet's lists, Listem):
         * it is looked for first, on TMDB and then with the add-on, off the main thread. Before (22
         * Aralık) such a title was turned away at once though it had one.
         */
        fun find(a: Activity, p: Pick, at: Pair<String, Int>? = null) {
            val known = Preload.better(p)
            val mine = ++finding
            if (at != null || known.trailer.isNotEmpty() || StreailerTrailers.cached(known) != null) {
                open(a, known, at)
                return
            }
            Glass.toast(a, "Fragman aranıyor…")
            Thread {
                val full = StreailerTrailers.official(known)?.also { Preload.keep(it) } ?: known
                if (full.trailer.isEmpty()) try { StreailerTrailers.lookup(full) } catch (_: Exception) {}
                a.runOnUiThread {
                    // Another page is open by now, or another film was asked for: nothing comes over it.
                    if (mine != finding || left(a)) return@runOnUiThread
                    if (ID.matches(bestTrailer(full))) open(a, full) else Glass.toast(a, "Fragman bulunamadı")
                }
            }.apply { isDaemon = true }.start()
        }

        private fun left(a: Activity) = a.isFinishing || a.isDestroyed || !a.hasWindowFocus()

        /**
         * The second the next trailer page starts at (a preview carried on); read once. Its own name: called as the
         * page's own [pendingStart], the page read that one, and every trailer carried on began again (27 Aralık).
         */
        @Volatile private var carriedFrom = 0

        /**
         * The film's trailer to show first, Turkish first: the trailer add-on's (Streailer) dubbed
         * one, the film list's dubbed one, the add-on's other Turkish one, the list's subtitled
         * one, then the film's own ([StreailerTrailers.choose]). Only what is already known: instant.
         */
        fun bestTrailer(p: Pick): String = StreailerTrailers.choose(p, StreailerTrailers.cached(p))

        /**
         * Films readied lately, with when ([warm]). Before (20 Aralık denetimi) a set that only grew
         * for the whole run: a film readied once was never readied again, even after its address had
         * gone stale ([YouTubeStreams] keeps one 30 minutes), and every film looked at stayed listed.
         */
        private val warmed = LinkedHashMap<String, Long>()
        /** A film is readied again after this (its address is kept 30 minutes). */
        internal const val WARM_AGAIN_MS = 25 * 60 * 1000L
        internal const val WARM_KEEP = 64

        /** True when [key] may be readied now (and marks it): not within [WARM_AGAIN_MS]; [WARM_KEEP] films kept. */
        internal fun claimWarm(key: String, now: Long = System.currentTimeMillis()): Boolean = synchronized(warmed) {
            val at = warmed[key]
            if (at != null && now - at in 0L until WARM_AGAIN_MS) return false
            warmed.remove(key)
            warmed[key] = now
            while (warmed.size > WARM_KEEP) warmed.remove(warmed.keys.first())
            true
        }

        internal fun warmedForTests(): Int = synchronized(warmed) { warmed.size }

        /**
         * One background lane for [warm], the newest few waiting: moving across film pages queued a
         * thread (and YouTube lookups) per film before; now an old wait gives way to the newest.
         */
        private val warmer = java.util.concurrent.ThreadPoolExecutor(
            1, 1, 30L, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue(3),
            { r -> Thread(r, "lexia-trailer-warm").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } },
            java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy()
        ).apply { allowCoreThreadTimeOut(true) }

        /** The tallest trailer picture and whether HDR: the chosen quality, within what the screen shows. */
        fun size(a: Activity): Pair<Int, Boolean> {
            val wanted = Prefs(a).trailerRes
            // As chosen in Ayarlar, on any screen (2K and 4K look sharper even on a 1080p one); never under 1080p.
            if (wanted <= 1080) return 1080 to false
            if (wanted < 2160) return 1440 to false
            return 2160 to TrailerDecoders.screenHdr(a)
        }

        /**
         * Readies [p]'s trailer before it is asked for (the remote is on "Fragmanı izle"): the add-on's
         * answer, then the video address at the size this page will want. Only the address, no video;
         * once per film every 25 minutes ([claimWarm]), and not in light mode or with the embedded player.
         */
        fun warm(a: Activity, p: Pick) {
            if (Fx.lite || p.trailer.isEmpty() || !Prefs(a).trailerNative || !claimWarm(p.key)) return
            // The same size the trailer page asks for.
            val (height, hdr) = size(a)
            try {
                warmer.execute {
                    try {
                        StreailerTrailers.lookup(p)
                        val id = bestTrailer(p)
                        if (ID.matches(id)) YouTubeStreams.find(id, height, TrailerDecoders::canDecode, hdr)
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Throwable) {
            }
        }

        /** The film's Turkish-dubbed trailer, else its Turkish-subtitled one; null when it has neither. */
        fun turkishTrailer(p: Pick): String? {
            val tr = java.util.Locale("tr", "TR")
            fun label(v: Video) = v.label.lowercase(tr)
            return (p.trailers.firstOrNull { v -> "dubla" in label(v) && "altyaz" !in label(v) && ID.matches(v.key) && AppleTrailers.open(v.key) }
                ?: p.trailers.firstOrNull { v -> "altyaz" in label(v) && ID.matches(v.key) })?.key
        }

        /** A marathon of these films' trailers (each film's dubbed one first). */
        fun marathon(a: Activity, films: List<Pick>) {
            val ok = films.filter { ID.matches(it.trailer) }
            pendingFilms = ok
            marathon(a, ok.map { bestTrailer(it) }, ok.map { it.title })
        }

        /** Handed to the page that [flow] opens. */
        private var pendingFlow: TrailerFlow? = null

        /**
         * "Fragman akışı": trailers in the owner's taste, one after another, no list to choose and no
         * last one. [first]: its first titles, already taken from [flow] (off the main thread).
         */
        internal fun flow(a: Activity, flow: TrailerFlow, first: List<Pick>) {
            if (first.none { ID.matches(it.trailer) }) return
            pendingFlow = flow
            marathon(a, first)
        }

        /** Several trailers one after another ("Fragman maratonu"); a trailer that cannot play is skipped. */
        fun marathon(a: Activity, ids: List<String>, titles: List<String>) {
            val ok = ids.indices.filter { ID.matches(ids[it]) }
            if (ok.isEmpty()) return
            a.startActivity(
                Intent(a, TrailerActivity::class.java)
                    .putExtra(EXTRA_ID, ids[ok[0]]).putExtra(EXTRA_TITLE, titles.getOrElse(ok[0]) { "" })
                    .putStringArrayListExtra(EXTRA_LIST, ArrayList(ok.map { ids[it] }))
                    .putStringArrayListExtra(EXTRA_TITLES, ArrayList(ok.map { titles.getOrElse(it) { "" } }))
            )
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }
        private val ID = Regex("^[A-Za-z0-9_-]{6,20}$")

        /** Opens a trailer: inside LeXia when the setting is on (Ayarlar › Filmler), otherwise in the YouTube app. */
        fun open(a: Activity, id: String, title: String) {
            if (!ID.matches(id)) {
                noPage()
                Glass.toast(a, "Fragman bulunamadı")
                return
            }
            val prefs = Prefs(a)
            if (prefs.trailerInApp) {
                a.startActivity(Intent(a, TrailerActivity::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_TITLE, title))
                a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
            } else {
                noPage()
                youtube(a, id)
            }
        }

        /** No page of LeXia's comes for what was handed over: the next one must not find it. */
        private fun noPage() {
            pendingFilms = emptyList()
            pendingPicture = null
            pendingChosen = false
            pendingEpisode = ""
            carriedFrom = 0
        }

        /** "Netflix'i", "Disney+'ı", "Prime Video'yu", "MUBI'yi", "Apple TV'yi": the name as an object. */
        fun accusative(name: String): String {
            val n = name.trim()
            if (n.endsWith("+")) return "$n'ı"
            if (n.uppercase().endsWith("TV")) return "$n'yi"
            val low = n.lowercase(java.util.Locale("tr", "TR"))
            val v = low.lastOrNull { it in "aıeiouöü" } ?: 'e'
            val ending = when (v) { 'a', 'ı' -> "ı"; 'e', 'i' -> "i"; 'o', 'u' -> "u"; else -> "ü" }
            // An empty name had no last letter and crashed: it gets no ending.
            val end = low.lastOrNull() ?: return n
            return if (end in "aıeiouöü") "$n'y$ending" else "$n'$ending"
        }

        /** "Netflix'te", "Prime Video'da", "Disney+'ta", "Apple TV'de", "MUBI'de": the name with -de/-da. */
        fun locative(name: String): String {
            val n = name.trim()
            val tr = java.util.Locale("tr", "TR")
            if (n.endsWith("+")) return "$n'ta"
            if (n.uppercase(tr).endsWith("TV")) return "$n'de"
            val low = n.lowercase(tr)
            val back = (low.lastOrNull { it in "aıeiouöü" } ?: 'e') in "aıou"
            val end = low.lastOrNull() ?: return n
            val hard = end in "çfhkpsştx"
            return "$n'" + (if (hard) "t" else "d") + (if (back) "a" else "e")
        }

        fun youtube(ctx: Context, id: String) {
            try {
                ctx.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$id"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: Exception) {
                Glass.toast(ctx, "Fragman açılamadı")
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var webLoaded = false
    /** LeXia's own script in YouTube's frame; null when this TV's web engine is too old for it. */
    private var tube: TubeInside? = null
    /** LeXia's own player and its picture; made the first time a trailer plays in it. */
    private var exo: ExoPlayer? = null
    private var playerView: PlayerView? = null
    /** The trailer's Turkish lines ([TrailerPrompter]), over the picture of either player. */
    private lateinit var captions: SubtitleView
    private val prompter = TrailerPrompter(this) { if (::captions.isInitialized) TrailerCaptions.show(captions, it, ui) }.also { it.heard = true }
    /** The controls' block (story, buttons, bar): the subtitles rise above it while it shows. */
    private var infoFoot: View? = null
    private var subtitleLift = SUBTITLE_LOW
    private var subtitleAnim: android.animation.ValueAnimator? = null
    /** The trailer on screen plays in LeXia's own player (not the web view). */
    private var nativeMode = false
    private var nativeStarted = false
    private var resumeOnReturn = false
    private var volumeFade: android.animation.ValueAnimator? = null
    /** Each search for streams gets a number; an answer to an older search is dropped. */
    private var findGeneration = 0
    private var pendingStart = 0
    private val finder = Workers.cached()
    /** Ayarlar › Fragman kalitesi (Full HD unless chosen otherwise: 4K/HDR wore the TV out, 29 Kasım). Films are not touched. */
    private val chosen by lazy { size(this).first }
    /** As chosen in Ayarlar; 1080 from the first one this TV could not carry. */
    private val maxHeight get() = HeroWeb.carried(chosen)
    private val hdr by lazy { size(this).second }
    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private lateinit var frame: FrameLayout

    // Controls, drawn by LeXia over YouTube's player (see the design: title top left, buttons and bar below).
    /** Everything shown on a key press or while paused; fades after four seconds of playing. */
    private lateinit var info: FrameLayout
    private lateinit var infoLabel: TextView
    private lateinit var infoTitle: TextView
    /** The film's title artwork, instead of its name when there is one. */
    private lateinit var infoLogo: ImageView
    /** Its story, in whole sentences. */
    private lateinit var infoStory: TextView
    /** The trailer has Turkish lines: "Altyazı" turns them on and off. */
    private var hasSubtitles = false
    private lateinit var infoMeta: LinearLayout
    private lateinit var buttons: LinearLayout
    private lateinit var nextCard: LinearLayout
    private lateinit var nextThumb: ImageView
    private lateinit var nextTitle: TextView
    private lateinit var track: FrameLayout
    private lateinit var barFill: View
    private lateinit var knob: View
    private lateinit var tip: TextView
    private lateinit var timeLeft: TextView
    /** Under the bar on the left: how far the trailer is (it stayed at 0:00, TV 30 Kasım). */
    private lateinit var timeNow: TextView
    private lateinit var hint: TextView
    /** Big play sign in a glass circle while paused. */
    /** Paused: the film's logo (or name) alone in the middle, no controls (as on the home screen). */
    private lateinit var pauseBox: LinearLayout
    private lateinit var pauseLogo: ImageView
    private lateinit var pauseTitle: TextView
    /** While a trailer loads, in the same place: the film's logo (or name), [status] under it. */
    private lateinit var waitLogo: ImageView
    private lateinit var waitTitle: TextView
    /** "+30 sn" while skipping with the arrows held. */
    private lateinit var status: TextView
    /** Black over the player until it plays and while paused: hides YouTube's title, logo and "more videos". */
    private lateinit var shield: View
    /** Two black halves that part like a cinema curtain when the first trailer starts, and close at the end. */
    private lateinit var curtainTop: View
    private lateinit var curtainLow: View
    private var curtainOpen = false
    /** The cast on the right, from "Oyuncular"; the trailer keeps playing. */
    private var castPanel: View? = null
    /** The film's own colour on the bar and knob. */
    private var barColor = Color.WHITE
    /** Top left as a trailer starts: age, genre, language, content warnings. */
    private lateinit var guide: TrailerAmbience.Guide
    /** The green card before the first trailer. */
    private lateinit var card: TrailerAmbience.Card
    /** The film's colours behind the picture, glowing in a wide trailer's black bands. */
    internal lateinit var glow: ImageView
    /** What the guide says about the film on screen (found off the main thread), and for which trailer. */
    private var guideFacts: List<Pair<String, String>>? = null
    private var guideFactsFor = ""
    /** The trailer whose guide was shown (once per trailer), and until when it may still come. */
    private var guideShownFor = ""
    private var guideDueUntil = 0L
    /** "Filmi izle" closed the curtain: it opens again when the viewer comes back. */
    private var curtainClosedForFilm = false

    private var id = ""
    private var currentTitle = ""
    private var playing = false
    private var paused = false
    private var done = false
    /** Marathon: every trailer and its title, and which one is on. */
    private var list: List<String> = emptyList()
    private var titles: List<String> = emptyList()
    private var at = 0
    /** "Fragman akışı": where the next trailers come from; null in a marathon or for one trailer. */
    private var flow: TrailerFlow? = null
    private var flowFilling = false
    /** The page is already turning to the next trailer (the end is told more than once). */
    private var flowTurning = false
    /** The trailer on screen did play; how many in a row did not; how many went by with no key pressed. */
    private var flowPlayed = false
    private var flowMisses = 0
    private var flowAlone = 0
    /** The films being played, when the opener gave them (same order as [list]). */
    private var films: List<Pick> = emptyList()
    /** The remote is on the buttons (▲); otherwise its keys run the trailer. */
    private var onButtons = false
    private var skipSum = 0
    /** Where the trailer is, 0..1, for the bar. */
    private var progress = 0f
    /** When a trailer ends: what to do next, instead of closing. */
    private var endCard: View? = null
    /** The film's own colour (0 until its picture is read): İzle, the name and the rings take it. */
    private var filmTint = 0
    /** "İzle" on the controls and on the end card, painted again when the film's colour arrives. */
    private var trayPlay: TextView? = null
    private var endPlay: TextView? = null
    private var endTitle: TextView? = null
    private var endLogo: ImageView? = null
    /** The shade under the controls ([Shades.TRAILER]). */
    private lateinit var veil: Shade
    /** The controls' upper floor (story and buttons): it slides up with ▲ and down with ▼. */
    private lateinit var tray: LinearLayout
    /** On the lower floor, left above the bar: the film's small logo (or name) while the tray is down. */
    private lateinit var mini: FrameLayout
    private lateinit var miniLogo: ImageView
    private lateinit var miniTitle: TextView
    /** "︿" over the bar: there is more above. */
    private lateinit var chevron: View
    private var trayOpen = false
    private val scrubDone = Runnable {
        knob.animate().alpha(0f).setDuration(D.MED).start()
        // The film's small name, away while the time stood in its place, comes back.
        tip.animate().alpha(0f).setDuration(D.MED).withEndAction { if (!trayOpen) mini.animate().alpha(1f).setDuration(D.MED).start() }.start()
    }
    private var countdown: Runnable? = null

    private val skipEnd = Runnable { skipSum = 0 }
    /** Nothing played after this long: the YouTube app takes over (or the next trailer). */
    private val giveUp = Runnable {
        if (!playing) {
            if (nativeMode) giveUpOnNative() else if (!tryOtherTrailer()) { if (list.size > 1) nextTrailer() else fallBack() }
        }
    }
    /**
     * The streams took too long to find: once on this page the film's next trailer is tried in
     * LeXia's player; a second time (or with none left) the embedded player starts instead.
     */
    private val nativeTooSlow = Runnable {
        findGeneration++
        AppleTrailers.failed(id)
        if (!slowOnce) {
            slowOnce = true
            if (anotherTrailer()) return@Runnable
        }
        nativeFailed()
        playInWeb(pendingStart)
    }
    private var slowOnce = false
    private val nativeListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!nativeMode) return
            if (isPlaying) {
                if (!nativeStarted) {
                    nativeStarted = true
                    nativeFailures = 0
                    AppleTrailers.played(id)
                    if (maxHeight > 1080) HeroWeb.watch(behindPage = false) {}
                    // Açılış süreleri: the page's first trailer, from opening to its picture.
                    if (openedAt > 0) Timings.add(this@TrailerActivity, Timings.TRAILER, android.os.SystemClock.uptimeMillis() - openedAt)
                    openedAt = 0L
                    fadeVolume(shownSource?.level ?: 1f, 1600)
                } else if (paused) {
                    endFading = false
                    fadeVolume(shownSource?.level ?: 1f, 220)
                }
                onPlaying()
            } else {
                val p = exo ?: return
                if (!p.playWhenReady && p.playbackState == Player.STATE_READY) onPaused()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (nativeMode && playbackState == Player.STATE_ENDED) showEnd()
        }

        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
            if (nativeMode && ::hint.isInitialized) fillHint()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (nativeMode) giveUpOnNative()
        }
    }
    /**
     * The controls go down while the trailer plays; left on the buttons, they go too after a
     * longer while (TV photo, 24 Kasım: the panel stayed up), and the first key brings them back.
     */
    private val hideInfo = Runnable {
        if (endCard != null || castPanel != null || (paused && onButtons)) return@Runnable
        if (onButtons) {
            onButtons = false
            currentFocus?.clearFocus()
            setButtonsFocusable(false)
        }
        info.animate().alpha(0f).setDuration(D.MED).withEndAction { if (!onButtons) setTray(false) }.start()
        // Paused: the controls give the middle back to the film's logo.
        if (paused) showPauseLogo()
    }
    /** While the controls are on screen, the time and bar follow the trailer twice a second. */
    private val tick = object : Runnable {
        override fun run() {
            cutEndCard()
            if (info.alpha > 0f) readTime()
            placeSubtitles()
            handler.postDelayed(this, 500)
        }
    }

    /**
     * The studio's end card ("SUBSCRIBE", "abone ol") drawn into the last seconds is not shown: the
     * trailer ends where YouTube's end screen starts, or before the channel's own card ([TrailerTrim]).
     */
    private fun cutEndCard() {
        if (!nativeMode || !playing || paused || endCard != null || done) return
        val p = exo ?: return
        val src = shownSource ?: return
        val length = p.duration
        val end = TrailerTrim.end(src.channel, src.title, length, src.endAt)
        if (end <= 0 || length <= 0) return
        val left = end - p.currentPosition
        handler.removeCallbacks(cutSoon)
        if (left <= 0) {
            p.playWhenReady = false
            showEnd()
            return
        }
        // Its last sound goes down with the cut, not off like a switch; gone back, it is heard again.
        if (left <= END_FADE_MS && !endFading) {
            endFading = true
            fadeVolume(0f, left)
        } else if (left > 1_000 && endFading) {
            endFading = false
            fadeVolume(src.level, 300)
        }
        if (left < 500 + END_FADE_MS) handler.postDelayed(cutSoon, if (left > END_FADE_MS) left - END_FADE_MS else left)
    }

    private var endFading = false

    /** Just as the card would come up: the clock looks twice a second only. */
    private val cutSoon = Runnable { cutEndCard() }

    /** Where the film's own part of the video starts and ends in LeXia's player (ms), without what its channel put around it. */
    private fun ownFrame(p: Player): LongRange? {
        val src = shownSource ?: return null
        if (p.duration <= 0) return null
        val end = TrailerTrim.end(src.channel, src.title, p.duration, src.endAt).takeIf { it > 0 } ?: p.duration
        return TrailerTrim.start(src.channel, src.title)..end
    }

    /** The film's picture while its trailer loads: never a black screen in between; it fades as the trailer plays. */
    private lateinit var still: ImageView
    private var stillGeneration = 0
    /** Opened out of a card, on its picture ([Passage.trailer]): it goes back there too. */
    private var grown = false
    private var dimmed = false

    private fun showStill() {
        // The picture stands already: the lights go down on it, and it settles.
        if (grown && !dimmed) {
            dimmed = true
            still.animate().alpha(STILL_ALPHA).scaleX(1f).scaleY(1f).translationX(0f).setDuration(D.SLOW).start()
            return
        }
        val path = film()?.backdrop?.takeIf { it.isNotEmpty() } ?: return
        val mine = ++stillGeneration
        Thread {
            val b = screenPicture(path) { mine == stillGeneration }
            runOnUiThread {
                if (b == null || isFinishing || isDestroyed || mine != stillGeneration || (playing && !waiting)) return@runOnUiThread
                still.setImageBitmap(b)
                still.animate().cancel()
                still.animate().alpha(STILL_ALPHA).setDuration(D.MED).start()
                // Nothing to read on the first card: the curtain parts onto the picture at once.
                if (!card.showing) openCurtain()
            }
        }.start()
    }

    /**
     * The film's picture for the whole screen: the full one when it is on disk already (the film
     * page's own), else the 1280 one, which comes sooner. Call it off the main thread.
     */
    private fun screenPicture(path: String, wanted: () -> Boolean = { true }): android.graphics.Bitmap? {
        val w = resources.displayMetrics.widthPixels
        val full = "https://image.tmdb.org/t/p/" + Img.backdropSize(w) + path
        return Net.bitmap(if (Net.onDisk(full)) full else "https://image.tmdb.org/t/p/w1280$path", w, true, wanted = wanted)
    }

    private fun hideStill() {
        stillGeneration++
        if (still.alpha == 0f) return
        still.animate().cancel()
        still.animate().alpha(0f).setDuration(D.SLOW).withEndAction { if (still.alpha == 0f) still.setImageDrawable(null) }.start()
    }

    /** The embedded trailer stuck and gathers more of itself ([HeroWeb.FLOW_JS]). */
    private var waiting = false

    /**
     * It stuck (kullanıcı, 24 Aralık, TV fotoğrafı): YouTube's words and its sign in the middle are not
     * to be seen. Dark at once, then the film's picture, as while a trailer loads.
     */
    private fun waitBegins() {
        if (done || paused || endCard != null || !playing) return
        waiting = true
        shield.animate().cancel()
        shield.alpha = 1f
        showStill()
        showWait("Fragman yükleniyor…")
    }

    /** It goes on where it was. */
    private fun waitEnds() {
        if (!waiting) return
        waitOver()
        hideStill()
        if (!paused && endCard == null) shieldTo(0f)
    }

    /** No longer a wait (it goes on, the viewer paused it, or something else came): its words go. */
    private fun waitOver() {
        if (!waiting) return
        waiting = false
        hideWait()
    }

    /** The film's logo (or name) in the middle and [line] under it, while its trailer is on its way; [after] ms, softly. */
    private fun showWait(line: String, after: Long = 0L) {
        status.text = line
        fillWait()
        for (v in listOf(waitLogo, waitTitle, status)) v.animate().alpha(1f).setStartDelay(after).setDuration(D.MED).start()
    }

    private fun hideWait() {
        for (v in listOf(waitLogo, waitTitle, status)) v.animate().alpha(0f).setStartDelay(0).setDuration(D.MED).start()
    }

    private fun fillWait() {
        val late = waitLogo.visibility != View.VISIBLE && status.alpha > 0f && !playing
        fillMiddle(waitLogo, waitTitle)
        // It came after its line: softly.
        if (late && waitLogo.visibility == View.VISIBLE) {
            waitLogo.alpha = 0f
            waitLogo.animate().alpha(1f).setStartDelay(0).setDuration(D.MED).start()
        }
    }

    /** In the middle of the screen: a place for the film's logo or name, and [line] under it. */
    private fun middle(line: TextView): Triple<LinearLayout, ImageView, TextView> {
        val box = ui.vbox()
        box.gravity = Gravity.CENTER_HORIZONTAL
        val logo = ImageView(this)
        logo.visibility = View.GONE
        box.addView(logo, ui.ll(ui.wrap, ui.wrap))
        val name = ui.text("", 72, C.TEXT, 800)
        name.gravity = Gravity.CENTER
        name.maxWidth = ui.u(1300)
        name.maxLines = 2
        name.ellipsize = TextUtils.TruncateAt.END
        box.addView(name, ui.ll(ui.wrap, ui.wrap))
        box.addView(line, ui.ll(ui.wrap, ui.wrap, top = 34))
        frame.addView(box, ui.fl(ui.wrap, ui.wrap, Gravity.CENTER))
        return Triple(box, logo, name)
    }

    /** The film as it stands over its facts, its logo or its name, large into [logo] and [name]. */
    private fun fillMiddle(logo: ImageView, name: TextView) {
        val b = filmLogo()
        if (b != null) HomeLook.logo(logo, b, ui, LOGO_WIDE, 330, 150_000)
        logo.visibility = if (b != null) View.VISIBLE else View.GONE
        name.text = film()?.title ?: currentTitle
        // Its logo is still on its way: the name keeps the place, unseen.
        name.visibility = if (name.text.isBlank()) View.GONE else infoTitle.visibility
        HomeLook.tintTitle(name, filmTint)
    }

    /** The film's logo, when it has one and it is here. */
    private fun filmLogo(): android.graphics.Bitmap? = if (infoLogo.visibility == View.VISIBLE) Img.bitmapOf(infoLogo) else null

    private fun shieldTo(a: Float) {
        shield.animate().cancel()
        shield.animate().alpha(a).setDuration(D.MED).start()
    }

    @SuppressLint("SetJavaScriptEnabled")
    /** When the page opened, until its first trailer shows (Açılış süreleri); 0 once measured. */
    private var openedAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openedAt = android.os.SystemClock.uptimeMillis()
        id = intent.getStringExtra(EXTRA_ID) ?: ""
        prefs = Prefs(this)
        Taste.looked()
        films = pendingFilms
        pendingFilms = emptyList()
        flow = pendingFlow
        pendingFlow = null
        // Which films are only in cinemas: their "Filmi izle" does not show.
        Thread {
            PickFile.json(applicationContext)
            runOnUiThread {
                if (!isFinishing && !isDestroyed && ::buttons.isInitialized && buttons.findFocus() == null) bindFilm()
            }
        }.start()
        val on = pendingPicture
        pendingPicture = null
        grown = on != null
        // A film's main trailer asked for: its Turkish-dubbed one first, when it has one.
        if (pendingChosen) films.forEach { switchedFor.add(it.key) }
        else films.firstOrNull { it.trailer == id }?.let { id = bestTrailer(it) }
        pendingChosen = false
        episodeVideo = pendingEpisode
        pendingEpisode = ""
        val title = intent.getStringExtra(EXTRA_TITLE) ?: ""
        list = intent.getStringArrayListExtra(EXTRA_LIST)?.filter { ID.matches(it) } ?: emptyList()
        titles = intent.getStringArrayListExtra(EXTRA_TITLES) ?: emptyList()
        if (!ID.matches(id)) {
            finish()
            return
        }
        ui = Ui(this)
        frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)
        frame.clipChildren = false
        glow = TrailerAmbience.glowView(ui, frame)

        shield = View(this)
        shield.setBackgroundColor(Color.BLACK)
        captions = SubtitleView(this)
        TrailerCaptions.style(captions, ui)
        captions.setBottomPaddingFraction(subtitleLift)
        frame.addView(captions, ui.fl(ui.match, ui.match))
        frame.addView(shield, ui.fl(ui.match, ui.match))
        still = ImageView(this)
        still.scaleType = ImageView.ScaleType.CENTER_CROP
        still.alpha = 0f
        frame.addView(still, ui.fl(ui.match, ui.match))
        val half = resources.displayMetrics.heightPixels / 2 + 2
        curtainTop = View(this)
        curtainTop.setBackgroundColor(Color.BLACK)
        frame.addView(curtainTop, ui.fl(ui.match, half, Gravity.TOP))
        curtainLow = View(this)
        curtainLow.setBackgroundColor(Color.BLACK)
        frame.addView(curtainLow, ui.fl(ui.match, half, Gravity.BOTTOM))
        if (on != null) {
            // The very picture its card grew into, as it stood there: no curtain, no moment of black.
            still.setImageBitmap(on)
            still.colorFilter = Fx.grading
            still.alpha = 1f
            still.scaleX = Passage.CLOSE
            still.scaleY = Passage.CLOSE
            still.translationX = ui.uf(Passage.ASIDE)
            curtainOpen = true
            curtainTop.translationY = -half.toFloat()
            curtainLow.translationY = half.toFloat()
        }

        val pauseHint = ui.text("OK: devam et   ·   ▲ seçenekler", 20, C.TEXT2, 600)
        pauseHint.letterSpacing = 0.04f
        middle(pauseHint).let { (box, logo, name) ->
            pauseBox = box
            pauseLogo = logo
            pauseTitle = name
        }
        pauseBox.alpha = 0f
        pauseBox.visibility = View.GONE

        status = ui.text("", 26, C.TEXT, 500)
        status.setShadowLayer(ui.uf(18), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
        middle(status).let { (_, logo, name) ->
            waitLogo = logo
            waitTitle = name
        }
        for (v in listOf(waitLogo, waitTitle, status)) v.alpha = 0f

        currentTitle = title
        buildControls()
        guide = TrailerAmbience.Guide(ui, frame)
        card = TrailerAmbience.Card(ui, frame)
        setContentView(frame)
        // No card before the first trailer (the viewer asked): the guide at the top left says it all.
        bindFilm()
        // Not for one that is there at once (it goes on from the film's page): no words in a blink.
        showWait("Fragman yükleniyor…", after = 250L)
        // The film's details stay hidden while the trailer plays (TV photo, 20 Aralık: they covered
        // the picture); the remote's ⓘ (or ▲) brings them up, ⓘ again puts them away.
        info.alpha = 0f
        handler.post(tick)

        // Opened from a trailer already playing behind the page: it carries on, no question asked.
        val goOn = carriedFrom.also { carriedFrom = 0 }
        // A trailer left half way: carry on from there, or start again (a marathon always starts at the top).
        val saved = if (list.size <= 1) prefs.trailerAt[id] ?: 0 else 0
        if (goOn > 0 && savedInstanceState == null) {
            startTrailer(goOn)
        } else if (saved >= 8) {
            // Nothing loads while the question stands: the film's picture behind it, without the words of a wait.
            hideWait()
            showStill()
            fun go(at: Int) {
                showWait("Fragman yükleniyor…", after = 250L)
                startTrailer(at)
            }
            Dialogs.list(
                this, "Kaldığın yerden?", listOf("Kaldığın yerden devam et" to clock(saved.toDouble()), "Baştan başla" to ""),
                subtitle = title, icon = R.drawable.ic_film, cancel = { go(0) }
            ) { i -> go(if (i == 0) saved else 0) }
        } else {
            startTrailer(0)
        }
    }

    /**
     * The screen stays on while a trailer plays or is on its way. Paused, or over with nothing to follow by
     * itself, LeXia's screensaver comes after its time ([PageSaver]); with that off the TV's own sleep setting
     * has its say: the page held one still picture on the screen all night.
     */
    private fun keepAwake(on: Boolean) {
        moves = on
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if ((window.attributes.flags and flag != 0) != on) {
            if (on) window.addFlags(flag) else window.clearFlags(flag)
        }
        PageSaver.changed(this)
    }

    /** A trailer plays or is on its way: no screensaver. */
    internal var moves = false
        private set

    // ---------- Which player ----------

    /** One of Apple's plays only here; YouTube's pages know nothing of it. */
    private fun nativeAllowed() = AppleTrailers.mine(id) || prefs.trailerNative && System.currentTimeMillis() >= nativeOffUntil && !YouTubeStreams.blocked()

    private fun nativeFailed() {
        if (++nativeFailures >= 2) {
            nativeFailures = 0
            nativeOffUntil = System.currentTimeMillis() + 30 * 60_000L
        }
    }

    /** Starts the trailer on screen ([id]) at [startSec]: LeXia's own player first, the embedded one otherwise. */
    private fun startTrailer(startSec: Int) {
        if (done || isFinishing) return
        keepAwake(true)
        waiting = false
        prompter.stop()
        handler.removeCallbacks(giveUp)
        handler.removeCallbacks(nativeTooSlow)
        // Another trailer was playing here (the next of a marathon, a second trailer of the film):
        // it goes quiet now, not when the new one has been found.
        if (nativeMode) {
            volumeFade?.cancel()
            exo?.stop()
        }
        if (!playing) showStill()
        if (!nativeAllowed()) {
            playInWeb(startSec)
            return
        }
        var wanted = id
        val mine = ++findGeneration
        pendingStart = startSec
        // The film's trailer chosen by LeXia (not by hand, not carried on from a preview): the
        // trailer add-on is asked first, for a few seconds at most, unless it already answered.
        val f = film()
        val askAddon = startSec == 0 && f != null && !AppleTrailers.mine(id) && f.key !in switchedFor && id == bestTrailer(f) &&
            !StreailerTrailers.known(f)
        handler.postDelayed(nativeTooSlow, if (askAddon) 8_000 + StreailerTrailers.WAIT_MS else 8_000)
        finder.execute {
            if (askAddon && f != null) {
                val better = StreailerTrailers.choose(f, StreailerTrailers.lookup(f), addonBad)
                if (better != wanted && ID.matches(better)) {
                    val was = wanted
                    wanted = better
                    runOnUiThread {
                        if (mine == findGeneration && !done && id == was) {
                            id = better
                            shownSource = null
                            if (buttons.findFocus() == null) bindFilm()
                        }
                    }
                }
            }
            val source = YouTubeStreams.find(wanted, maxHeight, TrailerDecoders::canDecode, hdr)
            runOnUiThread {
                if (mine != findGeneration || done || isFinishing || wanted != id) return@runOnUiThread
                handler.removeCallbacks(nativeTooSlow)
                if (source == null && YouTubeStreams.blocked()) {
                    // YouTube asks every app to prove it is not a bot (20 Aralık 2026): no other
                    // trailer would open here either; YouTube's embedded player at once.
                    playInWeb(startSec)
                } else if (source == null) {
                    // The add-on's trailer has no streams here: the film's own one, still in LeXia's player.
                    if (leaveAddonTrailer(film())) return@runOnUiThread
                    // Only this video would not open: the film's next trailer, quietly, in LeXia's player.
                    if (anotherTrailer()) return@runOnUiThread
                    // None of them opens: YouTube is not answering LeXia now; the embedded player, as a last resort.
                    webOnly()
                    playInWeb(startSec)
                } else if (StreailerTrailers.unofficial(wanted, source.channel, film())) {
                    leaveUnofficial()
                } else {
                    playNative(source, startSec)
                }
            }
        }
    }

    /** LeXia's own player could not play this trailer: the embedded one carries on from the same place. */
    private fun giveUpOnNative() {
        val at = ((exo?.currentPosition ?: 0L) / 1000L).toInt()
        // The add-on's trailer failed before it really played: the film's own trailer instead.
        if (!nativeStarted && leaveAddonTrailer(film())) return
        YouTubeStreams.forget(id)
        if (!nativeStarted) AppleTrailers.failed(id)
        // It broke off half way (its address went stale, the line dropped): asked for once more, on from there.
        // Another trailer began from its start in its place.
        if (nativeStarted && resumed.add(id)) {
            playing = false
            shieldTo(1f)
            showWait("Fragman yükleniyor…")
            startTrailer(at)
            return
        }
        if (anotherTrailer()) return
        if (!AppleTrailers.mine(id)) webOnly()
        playInWeb(if (nativeStarted) at else pendingStart)
    }

    /** Trailers that broke off while they played and were asked for again: once each. */
    private val resumed = HashSet<String>()

    /**
     * The trailer on screen would not open in LeXia's player: the film's next one, with no message
     * (the same path as a trailer that will not play at all, [tryOtherTrailer]).
     */
    private fun anotherTrailer(): Boolean = tryOtherTrailer()

    /** Every trailer failed in LeXia's player: YouTube is not answering it; the embedded player for 15 minutes. */
    private fun webOnly() {
        // One video that does not open says nothing about the others.
        if (id == episodeVideo) return
        nativeFailures = 0
        nativeOffUntil = System.currentTimeMillis() + 15 * 60_000L
    }

    /** What the trailer on screen was found to be, once its streams are known (its YouTube title, its dubs). */
    private var shownSource: TrailerSource? = null

    /**
     * The trailer's language: "dub" Turkish-dubbed, "sub" Turkish subtitles (in the picture),
     * "orig" original sound, "tr" Turkish but not known which, "" unknown. The video itself is
     * believed first (a Turkish sound track, its YouTube title), then the catalogue label: TMDB
     * sometimes calls a subtitled trailer dubbed, and "Türkçe altyazılı" is not a dub.
     */
    private fun trailerLanguage(): String {
        val tr = java.util.Locale("tr", "TR")
        val source = shownSource
        if (source?.turkishAudio == true) return "dub"
        // In YouTube's embedded player the video's own title comes from the page once it plays.
        val title = (source?.title ?: webTitle.takeIf { webTitleFor == id })?.lowercase(tr).orEmpty()
        if ("dubla" in title) return "dub"
        if ("altyaz" in title || "subtitle" in title) return "sub"
        val f = film()
        val label = f?.trailers?.firstOrNull { it.key == id }?.label?.lowercase(tr)
            ?: return f?.let { StreailerTrailers.cached(it) }?.takeIf { it.key == id }?.language ?: ""
        return when {
            "altyaz" in label || "subtitled" in label -> "sub"
            "dubla" in label -> "dub"
            "orijinal" in label || "original" in label -> "orig"
            "türkçe" in label || "turkish" in label -> "tr"
            else -> ""
        }
    }

    /**
     * No subtitles of LeXia's on top: the trailer is Turkish-dubbed, or its picture already carries
     * Turkish subtitles (TV photo, 25 Kasım: YouTube's translated lines showed under the trailer's own).
     */
    private fun currentTrailerDubbed(): Boolean = trailerLanguage().let { it == "dub" || it == "sub" }

    /** What the film's list or the trailer add-on calls the trailer on screen. */
    private fun catalogueLabel(): String {
        val f = film() ?: return ""
        return (f.trailers.firstOrNull { it.key == id }?.label ?: StreailerTrailers.cached(f)?.takeIf { it.key == id }?.label).orEmpty()
    }

    /**
     * The trailer's Turkish lines are fetched while it plays ([TrailerWords]). Those of one that speaks Turkish are
     * seen only while the TV is silent. [clock]: LeXia's own player; none in YouTube's embedded one, which tells itself.
     */
    private fun askLines(facts: TrailerFacts, agent: String, fromStart: Boolean, clock: (() -> Long)?) {
        val mine = id
        fun has(lines: Boolean) {
            if (hasSubtitles == lines) return
            hasSubtitles = lines
            if (buttons.findFocus() == null) bindFilm()
        }
        if (facts.spoken) {
            has(false)
            prompter.ask(id, facts, agent, clock) { l -> if (clock == null && l != null) tube?.lines(mine, l.lines) }
            placeSubtitles()
            return
        }
        prompter.ask(id, facts, agent, clock) { l ->
            has(l?.lines?.isNotEmpty() == true)
            fillLabel()
            when {
                l == null && fromStart && !playing && turkishInstead() -> Unit
                clock != null -> Unit
                l == null -> {
                    tube?.youTubesOwn(mine)
                    web?.evaluateJavascript("tubeSubs=true;subs(player)", null)
                }
                else -> tube?.lines(mine, l.lines)
            }
        }
        placeSubtitles()
    }

    /** There is nothing to read in an original trailer: the film's dubbed or Turkish-subtitled one plays instead, once, with a short word. */
    private fun turkishInstead(): Boolean {
        val f = film() ?: return false
        if (!switchedFor.add(f.key)) return false
        val alt = turkishTrailer(f)?.takeIf { it != id } ?: return false
        web?.evaluateJavascript("try{halt();}catch(x){}", null)
        id = alt
        shownSource = null
        Glass.toast(this, "Türkçe fragmana geçildi")
        startTrailer(0)
        return true
    }

    /** YouTube's embedded player has a trailer: what it is and what it carries, before it plays. */
    private fun told(of: String, facts: TrailerFacts) {
        if (nativeMode || done || isFinishing || of != id) return
        known(facts.title)
        val all = facts.copy(label = catalogueLabel())
        if (!playing && all.wordless && turkishInstead()) return
        askLines(all, web?.settings?.userAgentString.orEmpty(), !playing, null)
    }

    /** Now the video itself is known: its badge says what it really is (as in LeXia's player). */
    private fun known(title: String) {
        if (webTitleFor == id) return
        val before = trailerLanguage()
        webTitle = title
        webTitleFor = id
        if (trailerLanguage() != before && buttons.findFocus() == null) bindFilm()
    }

    /** The embedded player's video title ("… Türkçe Altyazılı Fragman") and which trailer it is of. */
    private var webTitle: String? = null
    private var webTitleFor = ""

    /** Films whose trailer was already changed for a Turkish one (or chosen by hand): once is enough. */
    private val switchedFor = HashSet<String>()

    private fun playNative(source: TrailerSource, startSec: Int) {
        // Now the video itself is known: its badge says what it really is.
        val before = trailerLanguage()
        shownSource = source
        val facts = TrailerFacts(source, catalogueLabel())
        if (startSec == 0 && facts.wordless && turkishInstead()) return
        if (trailerLanguage() != before && buttons.findFocus() == null) bindFilm()
        web?.let {
            it.evaluateJavascript("try{halt();}catch(x){}", null)
            it.visibility = View.INVISIBLE
        }
        val view = playerView ?: PlayerView(this).also { v ->
            v.useController = false
            v.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
            v.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            // Clear around the picture: the film's colours glow there (wide trailers' bands).
            v.setBackgroundColor(Color.TRANSPARENT)
            v.isFocusable = false
            v.descendantFocusability = FrameLayout.FOCUS_BLOCK_DESCENDANTS
            // Under the lines, the black shield and the controls, where the web view sits too.
            frame.addView(v, frame.indexOfChild(captions), ui.fl(ui.match, ui.match))
            playerView = v
        }
        view.visibility = View.VISIBLE
        val player = exo ?: ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(MediaC.USAGE_MEDIA).setContentType(MediaC.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true
            )
            .setLoadControl(TrailerBuffer.control())
            .build().also { p ->
                p.addListener(nativeListener)
                // Its Turkish lines are LeXia's own ([TrailerWords]), not a track of the video's.
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(MediaC.TRACK_TYPE_TEXT, true).build()
                exo = p
            }
        view.player = player

        askLines(facts, source.userAgent, startSec == 0) { exo?.currentPosition ?: 0L }
        val item = MediaItem.Builder().setUri(source.video)
        if (source.hls) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        val sources = DefaultMediaSourceFactory(YouTubeChunkedDataSource.Factory(source.userAgent))
        val picture = if (AppleTrailers.mine(id)) AppleTrailers.media(source, maxHeight, hdr, quiet = false) else sources.createMediaSource(item.build())
        val media = if (source.audio != null) {
            MergingMediaSource(picture, sources.createMediaSource(MediaItem.fromUri(source.audio)))
        } else {
            picture
        }
        nativeMode = true
        nativeStarted = false
        pendingStart = startSec
        volumeFade?.cancel()
        endFading = false
        player.volume = 0f
        // Past the channel's own logo (Box Office Türkiye).
        player.setMediaSource(media, maxOf(startSec * 1000L, TrailerTrim.start(source.channel, source.title)))
        player.prepare()
        player.playWhenReady = true
        handler.removeCallbacks(giveUp)
        // Apple's has YouTube's behind it: not waited for that long.
        handler.postDelayed(giveUp, if (AppleTrailers.mine(id)) 9_000 else 15_000)
    }

    private fun stopNative() {
        nativeMode = false
        volumeFade?.cancel()
        exo?.let {
            it.stop()
            it.clearMediaItems()
        }
        playerView?.visibility = View.GONE
    }

    private fun fadeVolume(to: Float, ms: Long) {
        val p = exo ?: return
        volumeFade?.cancel()
        volumeFade = android.animation.ValueAnimator.ofFloat(p.volume, to).apply {
            duration = ms
            addUpdateListener { exo?.volume = it.animatedValue as Float }
            start()
        }
    }

    /** Yumuşak duraklatma, as in the film player: the sound goes down in under a tenth of a second, then it stops. */
    private val softPause = com.nuvio.tv.LeXiaSoftPause { ms, run -> handler.postDelayed(run, ms) }

    private fun pauseNative() {
        val p = exo ?: return
        // Nothing to hear yet: at once.
        if (!p.isPlaying || p.volume <= 0f) {
            p.playWhenReady = false
            return
        }
        val source = shownSource
        val full = source?.level ?: 1f
        volumeFade?.cancel()
        softPause.then(p.volume / full, { if (volumeFade?.isRunning != true) exo?.volume = it * full }, { exo?.isPlaying == true }) {
            // The next trailer may have come in between.
            if (shownSource === source) exo?.playWhenReady = false
        }
    }

    /** YouTube's embedded player takes the trailer on screen, from [startSec] when it is its first. */
    private fun playInWeb(startSec: Int) {
        // The embedded player cannot tell whose channel it is: a YouTube search answer is not played
        // there at all (TV, 17 Aralık: no fan uploads).
        // A YouTube search answer: the page tells its channel once it plays ("p|<channel>"), and
        // anyone's upload is left then (17 Aralık: no fan videos).
        // An answer of the stream search still on its way is no longer wanted.
        findGeneration++
        handler.removeCallbacks(nativeTooSlow)
        stopNative()
        if (AppleTrailers.mine(id)) {
            AppleTrailers.failed(id)
            if (tryOtherTrailer()) return
            if (list.size > 1) nextTrailer() else finish()
            return
        }
        val w = ensureWeb()
        if (w == null) {
            fallBack()
            return
        }
        w.visibility = View.VISIBLE
        if (!webLoaded) {
            load(w, startSec)
        } else {
            w.evaluateJavascript("noSubs=${currentTrailerDubbed()};sharp('${HeroWeb.asked(maxHeight)}');play('${jsId(id)}')", null)
            // The same trailer again in the same player: YouTube does not tell it twice.
            val again = id
            tube?.told(again)?.let { facts -> handler.post { told(again, facts) } }
            handler.removeCallbacks(giveUp)
            handler.postDelayed(giveUp, 15000)
        }
    }

    /** The embedded player's engine went: once it is made again where the trailer was; a second time the page closes. */
    private var webCrashes = 0

    /** Between [onPause] and [onResume]; the engine that went meanwhile is made again in [onResume]. */
    private var away = false
    private var webOnReturn = false
    private var webReturnAt = 0

    private fun webGone(w: WebView) {
        val current = web === w
        if (current) {
            web = null
            tube = null
            webLoaded = false
        }
        (w.parent as? android.view.ViewGroup)?.removeView(w)
        try { w.destroy() } catch (_: Throwable) {}
        // A page already let go (or one that went twice): the player playing now is not its.
        if (!current) return
        if (done || isFinishing || nativeMode) return
        handler.removeCallbacks(giveUp)
        // Away (Home, another app): the TV took the engine back. Made again on return, not now: a new
        // page would start the trailer unseen behind Home.
        if (away) {
            webOnReturn = true
            webReturnAt = prefs.trailerAt[id] ?: 0
            return
        }
        if (++webCrashes <= 1) {
            // After this call: the engine is still tearing the old page down.
            val at = prefs.trailerAt[id] ?: 0
            handler.removeCallbacks(webAgain)
            webAgainAt = at
            handler.post(webAgain)
            return
        }
        handler.removeCallbacks(webAgain)
        done = true
        Glass.toast(this, "Fragman oynatıcısı kapandı, birazdan yeniden dene")
        finish()
    }

    /** The player made again after its engine went (posted from [webGone]); not once the page has left. */
    private var webAgainAt = 0
    private val webAgain = Runnable {
        if (done || isFinishing || isDestroyed || nativeMode || web != null) return@Runnable
        if (away) {
            webOnReturn = true
            webReturnAt = webAgainAt
            return@Runnable
        }
        playInWeb(webAgainAt)
    }

    /**
     * A YouTube id as it may stand in the page's code: only its own letters. Ids come from add-ons and
     * searches too; one with a quote in it could have run its own code in the player page.
     */
    private fun jsId(v: String) = v.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }.take(64)

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWeb(): WebView? {
        web?.let { return it }
        // Some TVs have no working web view; then the YouTube app it is.
        val w = try {
            WebView(this)
        } catch (e: Throwable) {
            null
        }
        if (w == null) return null
        web = w
        w.setBackgroundColor(Color.BLACK)
        w.isFocusable = false
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.settings.setSupportZoom(false)
        w.webViewClient = object : WebViewClient() {
            // Links inside the player (YouTube logo, "watch on YouTube") open the YouTube app instead.
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                fallBack()
                return true
            }

            // The web engine's own process died (a crash, or the TV took its memory back). Unhandled,
            // Android ends LeXia with it (20 Aralık denetimi): the page makes a new player instead.
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                webGone(view)
                return true
            }
        }
        // The page reports back through its title: "p" playing, "pause", "end" finished, "e:<code>" error;
        // "h" gathers its first seconds, "w" stuck, "c" goes on (HeroWeb.FLOW_JS).
        w.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView, t: String?) {
                // The trailer moved to LeXia's own player, or this is a page that already went: stale.
                if (nativeMode || view !== web) return
                when {
                    t == "p" || t?.startsWith("p|") == true -> {
                        // A YouTube search answer plays only from an official channel (17 Aralık).
                        val rest = t!!.substringAfter("p|", "")
                        val channel = rest.substringBefore('|')
                        if (rest.contains('|')) known(rest.substringAfter('|'))
                        if (StreailerTrailers.unofficial(id, channel, film())) {
                            view.evaluateJavascript("halt()", null)
                            leaveUnofficial()
                        } else {
                            onPlaying()
                            HeroWeb.watch(behindPage = false) { if (web === view) view.evaluateJavascript("sharp('auto')", null) }
                        }
                    }
                    t?.startsWith("q:") == true -> showWebQuality(t.substring(2))
                    t == "pause" -> onPaused()
                    t == "w" -> waitBegins()
                    t == "c" -> waitEnds()
                    // It is there and gathers its first seconds: not one that will not open.
                    t == "h" -> if (!playing) {
                        handler.removeCallbacks(giveUp)
                        handler.postDelayed(giveUp, 15000)
                    }
                    t == "end" -> showEnd()
                    t != null && t.startsWith("e:") -> if (tryOtherTrailer()) Unit
                        else if (list.size > 1 && at < list.size - 1) nextTrailer() else fallBack()
                }
            }
        }
        tube = TubeInside.into(w)?.also { t ->
            t.onTrailer = { of, facts -> if (web === w) told(of, facts) }
            t.onLine = { of, line -> if (web === w && !nativeMode) prompter.due(of, line) }
        }
        // Above the film's glow (at the bottom), never under it: the glow lay over YouTube's picture
        // and washed it out (TV photo, 2 Aralık). Its black covers the glow; the bands stay dark.
        frame.addView(w, frame.indexOfChild(glow) + 1, ui.fl(ui.match, ui.match))
        return w
    }

    /**
     * YouTube's own iframe player. The page address is LeXia's site, so YouTube knows where it is embedded.
     * The frame is taller than the screen (same width): the video keeps the full width with no zoom, while
     * YouTube's title (frame top) and logo and "more videos" (frame bottom) fall off the screen.
     * A marathon keeps a second, hidden player with the next trailer ready, so the next one starts at once.
     * The sound rises softly at the start and falls at the end.
     */
    private fun load(w: WebView, start: Int) {
        if (done || isFinishing) return
        val html = """
            <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>html,body{margin:0;height:100%;background:#000;overflow:hidden}.f{position:fixed;left:0;top:-20vh;width:100vw;height:140vh;pointer-events:none}.f iframe{width:100%;height:100%;border:0}</style>
            </head><body><div class="f" id="w0"><div id="p0"></div></div><div class="f" id="w1" style="visibility:hidden"><div id="p1"></div></div>
            <script src="https://www.youtube.com/iframe_api"></script>
            <script>
            // want: a trailer asked for while YouTube's player was still loading; it plays, not the first (it was lost, 22 Aralık).
            var P=[null,null],cur=0,cued=['',''],ready=[false,false],player=null,fading=null,faded=false,cut=0,want='';
            // What the channel puts around the trailer (TrailerTrim): from, to = the film's own part of the video.
            ${TrailerTrim.JS}
            var begun=false,from=0,to=0,turn=0,soon=null,who='',what='',which='';
            // YouTube knows the length exactly only once the trailer plays, and its end screen may be told later: the cut follows.
            function sized(){if(!begun||ending)return;var len=0;try{len=player.getDuration();}catch(x){}if(!(len>0))return;
              var tr=lexiaTrim(who,what,len,ends[which]);cut=to=tr.to;from=tr.from;}
            var lastQ='';
            setInterval(function(){try{if(!player||player.getPlayerState()!==1)return;var q=player.getPlaybackQuality()||'';if(q&&q!==lastQ){lastQ=q;document.title='q:'+q;}}catch(x){}},2000);
            // ending: the pause made here to cut the end card is not the viewer's (it would draw the pause look over the end).
            var ending=false;
            function left(){return cut>0&&player&&player.getPlayerState()===1?cut-player.getCurrentTime():99;}
            function atEnd(){try{if(left()<=0.05){cut=0;ending=true;document.title='end';player.pauseVideo();}}catch(x){}}
            // Its last sound goes down with the cut (low), not off like a switch; gone back, it is heard again.
            var low=false;
            function heard(){if(low){low=false;fadeTo(100,300);}}
            // Looked at once a second; in the last one, just as the card would come up.
            function lastLook(){clearTimeout(soon);var l=left();if(l<=0.05){atEnd();return;}
              if(l<=0.35&&!low){low=true;fadeTo(0,l*1000);}soon=setTimeout(lastLook,(l>0.35?l-0.35:l)*1000);}
            setInterval(function(){sized();atEnd();try{var l=left();if(l>1)heard();if(l<1.1)lastLook();else clearTimeout(soon);}catch(x){}},1000);
            var PV={autoplay:0,controls:0,rel:0,playsinline:1,iv_load_policy:3,modestbranding:1,fs:0,disablekb:1,cc_load_policy:0,cc_lang_pref:'tr',hl:'tr'};
            function mk(i,v,start){
              var pv={};for(var k in PV)pv[k]=PV[k];if(start>0)pv.start=start;
              P[i]=new YT.Player('p'+i,{videoId:v,playerVars:pv,
                events:{
                  onReady:function(e){ready[i]=true;subs(e.target);
                    if(i===cur){player=e.target;e.target.setVolume(0);if(want&&want!==v)e.target.loadVideoById(want);else e.target.playVideo();want='';}
                    else if(cued[i]&&cued[i]!==v){e.target.cueVideoById(cued[i]);}},
                  onApiChange:function(e){subs(e.target);},
                  onStateChange:function(e){if(i!==cur||lexiaFlow(e.target,e.data))return;
                    if(e.data===1){ending=false;var d={};try{d=e.target.getVideoData()||{};}catch(x){}var a=String(d.author||'');
                      var len=0,now=0;try{len=e.target.getDuration();now=e.target.getCurrentTime()||0;}catch(x){}
                      who=a;what=d.title;which=d.video_id;var tr=lexiaTrim(a,d.title,len,ends[which]);cut=to=tr.to;from=tr.from;
                      if(!begun){begun=true;
                        // Past the channel's logo while the film's picture still covers the screen; told once the film itself plays.
                        if(now<from-0.3||(to>0&&now>=to-1)){var n=turn;e.target.seekTo(from,true);
                          setTimeout(function(){try{if(n===turn&&!faded&&!flow&&e.target.getPlayerState()===1)first(e,a,d);}catch(x){}},900);return;}}
                      if(faded)shown(e,a,d);else first(e,a,d);}
                    else if(e.data===0)document.title='end';else if(e.data===2&&!ending&&(faded||!begun))document.title='pause';},
                  onError:function(e){if(i===cur)document.title='e:'+e.data;}
                }});
            }
            // Shown once its first seconds are in (HeroWeb.FLOW_JS).
            function first(e,a,d){lexiaReady(e.target,function(){shown(e,a,d);});}
            function shown(e,a,d){document.title='p|'+a.replace(/\|/g,' ')+'|'+String(d.title||'');if(!faded){faded=true;fadeTo(100,1600);}setTimeout(function(){subs(e.target);},400);setTimeout(function(){subs(e.target);},2500);}
            function onYouTubeIframeAPIReady(){if(want)mk(0,want,0);else mk(0,'${jsId(id)}',$start);}
            // Subtitles: the trailer's own Turkish ones, else another language's translated to Turkish (HeroWeb.SUBS_JS).
            // A Turkish-dubbed trailer: no subtitles at all (noSubs, set by the app for each trailer).
            var noSubs=${currentTrailerDubbed()};
            ${HeroWeb.SUBS_JS}
            // YouTube's words hidden inside its own frame, and where its end screen starts.
            ${TubeInside.PAGE_JS}
            sharp('${HeroWeb.asked(maxHeight)}');
            // It does not come fast enough: the film's picture covers it ("w") until it goes on ("c").
            ${HeroWeb.FLOW_JS}
            function flSay(m){document.title=m;}
            function flUp(){fadeTo(aim,600);}
            function subs(pl){lexiaSubs(pl,!noSubs&&(!inside||tubeSubs));}
            // Both players' boxes fit the screen while captions show (HeroWeb.SUBS_JS `fit`).
            function lexiaBoxes(){return [document.getElementById('w0'),document.getElementById('w1')];}
            var aim=100;
            function fadeTo(t,ms){clearInterval(fading);aim=t;var p=player;if(!p||!p.setVolume)return;var v=0;try{v=p.getVolume();}catch(x){}
              var n=Math.max(1,Math.round(ms/50)),d=(t-v)/n,k=0;
              fading=setInterval(function(){k++;v+=d;try{p.setVolume(Math.max(0,Math.min(100,Math.round(v))));}catch(x){}if(k>=n)clearInterval(fading);},50);}
            // Paused while nothing comes, YouTube goes on telling that it waits (3): the viewer's pause is kept in flHeld.
            function going(){var s=player.getPlayerState();return s===1||(s===3&&!flHeld);}
            // Yumuşak duraklatma: the sound goes down first, in under a tenth of a second, and comes up again as softly.
            var hush=null;
            function hushed(){clearInterval(hush);hush=null;}
            function pauseNow(){if(!player||flow>1)return;if(flow)lexiaPause(player);else if(going()&&!hush){flHeld=true;clearInterval(fading);
              var p=player,k=0,v=100;try{v=p.getVolume();}catch(x){}
              hush=setInterval(function(){k++;try{p.setVolume(Math.round(v*(4-k)/4));}catch(x){}if(k>3){hushed();p.pauseVideo();}},20);}}
            function playNow(){if(!player||flow||player.getPlayerState()===1)return;flMine=true;flHeld=false;player.playVideo();if(faded)fadeTo(aim,250);}
            function toggle(){if(!player)return;if(flow||going())pauseNow();else playNow();}
            // Left (Home, another app) and back: a wait goes on where it was.
            function rest(){if(!player)return false;if(hush){hushed();player.pauseVideo();return false;}if(flow)flSeq++;else if(!going())return false;player.pauseVideo();return true;}
            function goOn(){if(!player)return;if(flow>1)flHold(player);else if(flow)flGather(player);else playNow();}
            function halt(){hushed();lexiaReset(player);if(player)player.stopVideo();}
            function seek(s){if(!player||flow>1)return;var waits=flow>0,now=lexiaAt(player),t=Math.max(from,now+s);if(to>0)t=Math.min(t,to-1);
              if(t<flBase||t>now+flAhead(player,now))flBase=t;
              if(waits){flFree(player);flLoudAgain(player);}
              if(cut-t>1)heard();
              flMine=true;lexiaJump(player,t);if(waits)player.playVideo();}
            // Where it is, its end, its state, where the film starts: "72.4|140|1|2".
            function place(){return (player&&player.getDuration)?(lexiaAt(player)+'|'+(to>0?to:player.getDuration())+'|'+player.getPlayerState()+'|'+from):'';}
            function play(v){hushed();lexiaReset(player);tubeSubs=false;document.title='';faded=false;low=false;cut=0;ending=false;begun=false;from=0;to=0;turn++;clearTimeout(soon);subTries=0;fit(false);lastQ='';clearInterval(fading);var o=1-cur;
              if(P[o]&&ready[o]&&cued[o]===v){try{player.stopVideo();}catch(x){}
                document.getElementById('w'+cur).style.visibility='hidden';document.getElementById('w'+o).style.visibility='visible';
                cur=o;player=P[o];cued[o]='';player.setVolume(0);player.playVideo();subs(player);}
              else{if(!player){want=v;return;}player.setVolume(0);player.loadVideoById(v);}}
            function prep(v){var o=1-cur;if(cued[o]===v)return;cued[o]=v;if(!P[o]){mk(o,v,0);}else if(ready[o]){P[o].cueVideoById(v);}}
            </script></body></html>
        """.trimIndent()
        webLoaded = true
        w.loadDataWithBaseURL(Net.OLD_SITE + "/", html, "text/html", "utf-8", null)
        handler.removeCallbacks(giveUp)
        handler.postDelayed(giveUp, 15000)
    }

    // ---------- Controls ----------

    private fun buildControls() {
        info = FrameLayout(this)
        info.clipChildren = false
        // Fading it needs no layer of its own: nothing in it lies over another word.
        info.forceHasOverlappingRendering(false)
        veil = Shade(this, Shades.TRAILER)
        info.addView(veil, ui.fl(ui.match, ui.u(Shades.TRAILER_HIGH), Gravity.BOTTOM))

        // Bottom left, over the buttons: the film's logo (or name), facts and story, as on Apple TV.
        val head = ui.vbox()
        infoLabel = ui.label("")
        head.addView(infoLabel)
        infoLogo = ImageView(this)
        infoLogo.visibility = View.GONE
        head.addView(infoLogo, ui.ll(ui.wrap, ui.wrap, top = 14))
        infoTitle = ui.text("", 58, C.TEXT, 800)
        infoTitle.letterSpacing = -0.02f
        infoTitle.maxLines = 2
        infoTitle.ellipsize = TextUtils.TruncateAt.END
        head.addView(infoTitle, ui.ll(ui.u(1300), ui.wrap, top = 10))
        infoMeta = ui.hbox()
        head.addView(infoMeta, ui.ll(ui.wrap, ui.wrap, top = 16))
        infoStory = ui.text("", 22, Color.argb(215, 255, 255, 255), 400)
        infoStory.maxLines = 3
        infoStory.ellipsize = TextUtils.TruncateAt.END
        infoStory.setLineSpacing(0f, 1.2f)
        head.addView(infoStory, ui.ll(ui.u(STORY_WIDE), ui.wrap, top = 14))

        // Bottom, two floors (as on Apple TV): above, the story and the buttons, which slide up with
        // ▲ and down with ▼; below, only the film's small logo, the bar and the times.
        val foot = ui.vbox()
        foot.clipChildren = false
        foot.clipToPadding = false
        tray = ui.vbox()
        tray.clipChildren = false
        tray.clipToPadding = false
        tray.forceHasOverlappingRendering(false)
        tray.addView(head, ui.ll(ui.match, ui.wrap, bottom = 30))
        val row = ui.hbox()
        row.clipChildren = false
        row.clipToPadding = false
        row.gravity = Gravity.CENTER_VERTICAL
        buttons = ui.hbox()
        buttons.clipChildren = false
        buttons.clipToPadding = false
        // As the home screen (HomeLook): İzle in the film's colour, round glass buttons named below.
        buttons.gravity = Gravity.TOP
        row.addView(buttons, ui.ll(0, ui.wrap, weight = 1f))
        nextCard = ui.hbox()
        nextCard.setPadding(ui.u(10), ui.u(10), ui.u(24), ui.u(10))
        nextCard.background = ui.glass(Color.argb(140, 20, 20, 26), D.PLATE, 2, 0.8f)
        nextThumb = ImageView(this)
        nextThumb.scaleType = ImageView.ScaleType.CENTER_CROP
        nextThumb.background = ui.round(Color.parseColor("#1C2A3A"), D.CARD)
        nextThumb.clipToOutline = true
        nextCard.addView(nextThumb, ui.ll(ui.u(150), ui.u(84)))
        val nextText = ui.vbox()
        nextText.addView(ui.text("SIRADAKİ  ·  ▼", 15, Color.argb(160, 255, 255, 255), 600).also { it.letterSpacing = 0.2f })
        nextTitle = ui.text("", 22, C.TEXT, 700)
        nextTitle.maxLines = 1
        nextTitle.ellipsize = TextUtils.TruncateAt.END
        nextText.addView(nextTitle, ui.ll(ui.u(260), ui.wrap, top = 4))
        nextCard.addView(nextText, ui.ll(ui.wrap, ui.wrap, left = 16))
        nextCard.visibility = View.GONE
        row.addView(nextCard)
        tray.addView(row, ui.ll(ui.match, ui.wrap, bottom = 34))
        tray.visibility = View.GONE
        foot.addView(tray, ui.ll(ui.match, ui.wrap))

        // The lower floor's top line: the small logo on the left, "︿" in the middle.
        val floor = FrameLayout(this)
        floor.clipChildren = false
        mini = FrameLayout(this)
        miniLogo = ImageView(this)
        mini.addView(miniLogo, ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.START))
        miniTitle = ui.text("", 28, C.TEXT, 700)
        miniTitle.maxLines = 1
        miniTitle.ellipsize = TextUtils.TruncateAt.END
        miniTitle.maxWidth = ui.u(1300)
        mini.addView(miniTitle, ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.START))
        floor.addView(mini, ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.START))
        // As in the film player: where the options are, a quiet word on the right.
        val up = ui.text("▲  Seçenekler", 28, Color.argb(215, 255, 255, 255), 500)
        up.letterSpacing = 0.02f
        chevron = up
        floor.addView(up, ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.END))
        foot.addView(floor, ui.ll(ui.match, ui.u(64)))

        // The bar, as the film player's: a track 4 (dp) thick in the film's colour, a round knob,
        // and over it where the trailer goes and by how much ("1:12  ·  +10 sn").
        val barBox = FrameLayout(this)
        barBox.clipChildren = false
        track = FrameLayout(this)
        track.background = ui.round(Color.argb(46, 255, 255, 255), 2)
        barFill = View(this)
        barFill.background = ui.round(Color.WHITE, 4)
        barFill.pivotX = 0f
        barFill.scaleX = 0f
        track.addView(barFill, ui.fl(ui.match, ui.match))
        val tlp = ui.fl(ui.match, ui.u(8), Gravity.CENTER_VERTICAL)
        barBox.addView(track, tlp)
        knob = View(this)
        knob.background = ui.round(Color.WHITE, 13, 6, Color.argb(50, 255, 255, 255))
        // The knob and the time over it show only while skipping.
        knob.alpha = 0f
        barBox.addView(knob, ui.fl(ui.u(32), ui.u(32), Gravity.CENTER_VERTICAL))
        tip = ui.text("0:00", 32, C.TEXT, 600)
        tip.fontFeatureSettings = "tnum"
        tip.setPadding(ui.u(24), ui.u(10), ui.u(24), ui.u(10))
        tip.background = ui.round(Color.argb(140, 0, 0, 0), 20)
        tip.alpha = 0f
        val tipLp = ui.fl(ui.wrap, ui.wrap, Gravity.TOP)
        tipLp.topMargin = -ui.u(72)
        barBox.addView(tip, tipLp)
        foot.addView(barBox, ui.ll(ui.match, ui.u(30), top = 14))
        val times = ui.hbox()
        // Readable from the sofa, as under the film player's bar.
        timeNow = ui.text("0:00", 32, Color.argb(210, 255, 255, 255), 500)
        timeNow.fontFeatureSettings = "tnum"
        times.addView(timeNow, ui.ll(0, ui.wrap, weight = 1f))
        timeLeft = ui.text("", 32, Color.argb(210, 255, 255, 255), 500)
        timeLeft.fontFeatureSettings = "tnum"
        times.addView(timeLeft)
        foot.addView(times, ui.ll(ui.match, ui.wrap, top = 8))
        // The keys line is gone: "︿" says there is more above.
        hint = ui.text("", 18, Color.argb(130, 255, 255, 255), 500)
        hint.visibility = View.GONE
        foot.addView(hint, ui.ll(ui.wrap, ui.wrap, top = 16))
        val flp = ui.fl(ui.match, ui.wrap, Gravity.BOTTOM)
        flp.setMargins(ui.u(110), 0, ui.u(110), ui.u(52))
        info.addView(foot, flp)
        infoFoot = foot
        frame.addView(info, ui.fl(ui.match, ui.match))
        track.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeKnob() }
    }

    /** Title, badges and buttons for the trailer on screen. */
    private fun bindFilm() {
        val p = film()
        fillLabel()
        infoTitle.text = p?.title ?: currentTitle
        LogoName.name(infoTitle, infoLogo)
        HomeLook.story(infoStory, p?.overview.orEmpty(), ui.u(STORY_WIDE))
        infoStory.visibility = if (infoStory.text.isNullOrBlank()) View.GONE else View.VISIBLE
        p?.logo?.takeIf { it.isNotEmpty() }?.let { path ->
            val want = id
            LogoName.wait(infoTitle, infoLogo)
            Thread {
                val b = Img.logo(path, ui.u(LOGO_WIDE))
                runOnUiThread {
                    if (isFinishing || id != want) return@runOnUiThread
                    if (b == null) LogoName.name(infoTitle, infoLogo)
                    else {
                        HomeLook.logo(infoLogo, b, ui, 760, 190, 84_000)
                        LogoName.came(infoTitle, infoLogo)
                    }
                    fillMini()
                    fillWait()
                }
            }.start()
            // Not here after its while: the name, in the middle too.
            handler.postDelayed({ if (id == want) fillWait() }, LogoName.WAIT_MS + 50)
        }
        infoMeta.removeAllViews()
        if (p != null) {
            fillFacts(infoMeta, p)
            filmColor(p)
            loadGuideFacts(p)
            if (flow == null) prepareSources(p) // the endless flow has no end card to say it on
        }
        // Buttons: İzle, then round glass ones named below (list or remind, details, trailers, language, subtitles, cast).
        buttons.removeAllViews()
        trayPlay = null
        if (p != null) {
            // The film itself, from the trailer (not before it is out, nor while it is only in cinemas).
            if (!upcoming(p) && !inCinemas(p) && p.id > 0) {
                val watch = HomeLook.play(ui, this, "İzle") { filmTint }
                watch.setOnClickListener { toFilm(p) }
                trayPlay = watch
                buttons.addView(watch, ui.ll(ui.wrap, ui.u(76), right = 14))
            }
            fun round(b: View) = buttons.addView(b, ui.ll(ui.wrap, ui.wrap, left = 8, right = 8))
            round(listButton(p))
            round(roundButton("Detaylar", R.drawable.ic_info) { details(p) })
            if (p.trailers.size > 1) round(roundButton("Fragmanlar", R.drawable.ic_film) { chooseTrailer(p) })
            // Sound and subtitles in one window, as in the film player (the language, and subtitles on or off).
            if (p.trailers.isNotEmpty() || StreailerTrailers.cached(p) != null || hasSubtitles) {
                val now = when (trailerLanguage()) { "dub", "tr" -> "Dublaj"; "sub" -> "Altyazılı"; else -> "Orijinal" }
                round(roundButton("Ses ve Altyazı · $now", R.drawable.ic_cc) { chooseSound(p) })
            }
            if (p.cast.isNotEmpty()) round(roundButton("Oyuncular", R.drawable.ic_people) { toggleCast(p) })
        }
        setButtonsFocusable(false)
        fillMini()
        if (!trayOpen) chevron.alpha = if (buttons.childCount > 0) 0.7f else 0f
        // The next trailer, in a marathon.
        val next = at + 1
        if (list.size > 1 && next < list.size) {
            nextCard.visibility = View.VISIBLE
            nextTitle.text = titles.getOrElse(next) { "" }
            nextThumb.setImageDrawable(null)
            films.firstOrNull { it.trailer == list[next] || it.trailers.any { v -> v.key == list[next] } }?.backdrop?.takeIf { it.isNotEmpty() }?.let { path ->
                Thread {
                    val b = Net.bitmap("https://image.tmdb.org/t/p/w300$path", ui.u(150), true)
                    runOnUiThread { if (b != null && !isFinishing) nextThumb.setImageBitmap(b) }
                }.start()
            }
        } else {
            nextCard.visibility = View.GONE
        }
        fillHint()
    }

    /** The film's facts in one row: where it is watched, its score, when it came or comes, its genres; within [most]. */
    private fun fillFacts(row: LinearLayout, p: Pick, most: Int = Int.MAX_VALUE) {
        val where = ui.whereBadge()
        ui.setWhere(where, when {
            p.provider.isNotEmpty() -> p.provider
            upcoming(p) -> null
            p.where.isNotEmpty() -> p.where.first()
            else -> null
        })
        if (where.visibility == View.VISIBLE) row.addView(where, ui.ll(ui.wrap, ui.wrap, right = 18))
        if (p.imdb > 0) row.addView(HomeLook.imdb(ui, p.imdb), ui.ll(ui.wrap, ui.wrap, right = 20))
        val date = if (upcoming(p)) releaseText(p) else p.year
        fun words(genres: Int) = listOf(date, p.genreWords(genres)).filter { it.isNotEmpty() }.joinToString("   ·   ")
        val t = ui.text(words(2), 21, C.TEXT2, 500)
        row.addView(t)
        row.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        if (row.measuredWidth > most) t.text = words(1)
    }

    /**
     * Over the film's name: which trailer this is and in which language ("RESMÎ FRAGMAN  ·  TÜRKÇE ALTYAZILI",
     * "79. BÖLÜM FRAGMANI"), in a marathon how far along. LeXia's own Turkish lines over an original one are said too.
     */
    private fun fillLabel() {
        val called = catalogueLabel().lowercase(TR)
        // An episode's trailer says whose.
        val episode = Regex("^(\\d+\\. sezon )?\\d+\\. bölüm ").containsMatchIn(called)
        val lines = if (!prompter.off && prompter.lines?.let { it.lines.isNotEmpty() && !it.spoken } == true) "TÜRKÇE ALTYAZI" else ""
        val language = when (trailerLanguage()) {
            "dub" -> "TÜRKÇE DUBLAJ"
            "sub" -> "TÜRKÇE ALTYAZILI"
            "orig" -> listOf("ORİJİNAL SES", lines).filter { it.isNotEmpty() }.joinToString("  ·  ")
            "tr" -> "TÜRKÇE"
            else -> lines
        }
        val kind = when {
            flow != null -> "FRAGMAN AKIŞI  ·  SANA GÖRE"
            list.size > 1 -> "FRAGMAN MARATONU  ·  ${at + 1} / ${list.size}"
            "teaser" in called || "tanıtım" in called -> "TEASER"
            "final" in called -> "FİNAL FRAGMANI"
            "official" in called || "resmi" in called || "resmî" in called -> "RESMÎ FRAGMAN"
            else -> "FRAGMAN"
        }
        infoLabel.text = if (episode) called.uppercase(TR) else listOf(kind, language).filter { it.isNotEmpty() }.joinToString("  ·  ")
    }

    /** The keys, and the picture's real size as it plays ("4K", "2K", "1080p"), not the one asked for. */
    private fun fillHint() {
        val f = if (nativeMode) exo?.videoFormat else null
        val web = webQuality.takeIf { !nativeMode && webQualityFor == id }
        if (web != null) showQualityName(web, null, "web/$web") else showQuality(f)
        hint.text = listOfNotNull(
            "◀ ▶  sar",
            "ⓘ  bilgi".takeIf { buttons.childCount > 0 },
            "▲  seçenekler".takeIf { buttons.childCount > 0 },
            "▼  sıradaki".takeIf { nextCard.visibility == View.VISIBLE },
            "Kırmızı  listem".takeIf { flow != null && buttons.childCount > 0 }
        ).joinToString("     ")
    }

    /** The real picture of the trailer as icon badges beside the title's facts ("4K UHD", "HDR"; 17 Aralık). */
    private var qualityView: View? = null
    /** What the badges show now ("1080p/6"): the same picture again is not drawn again. */
    private var qualityShown: String? = null

    /** YouTube's embedded player says what picture it plays ("hd1080"): the same badge as in LeXia's player. */
    private fun showWebQuality(q: String) {
        if (nativeMode) return
        val name = when (q) {
            "highres", "hd2880", "hd2160" -> "4K"
            "hd1440" -> "2K"
            "hd1080" -> "1080p"
            "hd720" -> "720p"
            // Said too: the sharper badge of a moment ago would stand over a smaller picture.
            "large" -> "480p"
            "medium" -> "360p"
            "small" -> "240p"
            "tiny" -> "144p"
            else -> return
        }
        webQuality = name
        webQualityFor = id
        showQualityName(name, null, "web/$name")
    }

    /** The embedded player's picture ("1080p") and of which trailer: kept when the facts are drawn again. */
    private var webQuality: String? = null
    private var webQualityFor = ""

    private fun showQuality(f: androidx.media3.common.Format?) {
        val name = f?.let { TrailerDecoders.label(it.width, it.height) }
        val shownKey = f?.let { "$name/${it.colorInfo?.colorTransfer}" }
        if (f == null || name == null) {
            if (shownKey == qualityShown && qualityView == null) return
            qualityShown = shownKey
            (qualityView?.parent as? android.view.ViewGroup)?.removeView(qualityView)
            qualityView = null
            return
        }
        showQualityName(name, f.colorInfo?.colorTransfer, shownKey)
    }

    private fun showQualityName(name: String, transfer: Int?, shownKey: String?) {
        if (shownKey == qualityShown && qualityView != null && qualityView?.parent === infoMeta) return
        qualityShown = shownKey
        (qualityView?.parent as? android.view.ViewGroup)?.removeView(qualityView)
        qualityView = null
        if (!::infoMeta.isInitialized) return
        val picture = QualityBadges.screen(name)
        val hdr = when (transfer) {
            androidx.media3.common.C.COLOR_TRANSFER_ST2084 -> QualityBadges.Badge(R.drawable.ic_q_sun, "HDR", "", QualityBadges.Tint.SUN)
            androidx.media3.common.C.COLOR_TRANSFER_HLG -> QualityBadges.Badge(R.drawable.ic_q_sun, "HLG", "", QualityBadges.Tint.SUN)
            else -> null
        }
        val badges = listOfNotNull(picture, hdr)
        if (badges.isEmpty()) return
        val v = QualityBadges(this, ui, badges, ui.uf(1), 22f, gap = 20f)
        infoMeta.addView(v, ui.ll(ui.wrap, ui.wrap, left = if (infoMeta.childCount > 0) 22 else 0))
        qualityView = v
    }

    private fun setButtonsFocusable(on: Boolean) {
        for (i in 0 until buttons.childCount) buttons.getChildAt(i).isFocusable = on
    }

    /** "14 Kasım'da vizyonda". */
    private fun releaseText(p: Pick): String {
        val c = java.util.Calendar.getInstance()
        try {
            c.time = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(p.release)!!
        } catch (e: Exception) {
            return "Yakında vizyonda"
        }
        val sfx = arrayOf("'ta", "'ta", "'ta", "'da", "'ta", "'da", "'da", "'ta", "'de", "'de", "'da", "'ta")
        return java.text.SimpleDateFormat("d MMMM", java.util.Locale("tr", "TR")).format(c.time) + sfx[c.get(java.util.Calendar.MONTH)] + " vizyonda"
    }

    private fun onPlaying() {
        keepAwake(true)
        playing = true
        waiting = false
        flowPlayed = true
        flowMisses = 0
        // The next handful, once this one is on screen (not while the page opens).
        fillFlow()
        paused = false
        hideStill()
        if (card.showing) {
            // The card stays long enough to be read, then goes, and the curtain parts.
            handler.postDelayed({
                card.hide()
                openCurtain()
            }, card.waitMs())
        } else {
            openCurtain()
        }
        if (guideShownFor != id) {
            guideShownFor = id
            guideDueUntil = System.currentTimeMillis() + 12_000
            handler.removeCallbacks(showGuide)
            handler.postDelayed(showGuide, if (curtainOpen) 1_200 else card.waitMs() + 1_800)
        }
        glow.animate().alpha(GLOW_ALPHA).setDuration(1_200).start()
        // Marathon: the next trailer waits ready in the hidden player.
        if (list.size > 1 && at + 1 < list.size) {
            val next = list[at + 1]
            if (nativeMode) {
                val height = maxHeight
                val wantsHdr = hdr
                finder.execute { YouTubeStreams.find(next, height, TrailerDecoders::canDecode, wantsHdr) }
            }
            // The YouTube page gets no second hidden player any more: two players at once froze and
            // closed LeXia on the TV during marathons. The next one loads when its turn comes.
        }
        hidePauseLogo()
        hideWait()
        // A moment after it starts: YouTube shows its title over the first frames.
        handler.postDelayed({ if (playing && !paused && !waiting && endCard == null) shieldTo(0f) }, 600)
        handler.removeCallbacks(hideInfo)
        handler.postDelayed(hideInfo, 4000)
    }

    private fun onPaused() {
        // The trailer has ended (its end card is up): a pause reported now is not the viewer's.
        if (done || endCard != null) return
        keepAwake(false)
        paused = true
        waitOver()
        guide.hide(quick = true)
        // YouTube's embedded player (the fallback) blurs and marks its own picture when paused
        // (TV photo, 25 Kasım: "cam düşüyor"): it goes almost dark under LeXia's pause instead.
        shieldTo(if (nativeMode) 0.6f else 0.95f)
        if (onButtons) {
            showInfo()
            return
        }
        handler.removeCallbacks(hideInfo)
        info.animate().cancel()
        info.animate().alpha(0f).setDuration(D.MED).start()
        showPauseLogo()
    }

    /** The film's logo in the middle while paused; the controls come back with ▲ or the arrows. */
    private fun showPauseLogo() {
        if (!paused || endCard != null) return
        fillMiddle(pauseLogo, pauseTitle)
        if (pauseBox.visibility == View.VISIBLE && pauseBox.alpha >= 1f) return
        pauseBox.animate().cancel()
        pauseBox.visibility = View.VISIBLE
        if (Fx.lite) {
            pauseBox.alpha = 1f
            return
        }
        pauseBox.alpha = 0f
        pauseBox.scaleX = 0.96f
        pauseBox.scaleY = 0.96f
        pauseBox.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(600)
            .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
    }

    private fun hidePauseLogo() {
        if (pauseBox.visibility != View.VISIBLE) return
        pauseBox.animate().cancel()
        pauseBox.animate().alpha(0f).setDuration(D.FAST).withEndAction { pauseBox.visibility = View.GONE }.start()
    }

    /** Shows the controls; they fade after four seconds while the trailer plays. */
    private fun showInfo() {
        handler.removeCallbacks(hideInfo)
        info.animate().cancel()
        info.alpha = 1f
        hidePauseLogo()
        readTime()
        placeSubtitles()
        handler.postDelayed(hideInfo, if (onButtons) 8000L else 4000L)
    }

    /**
     * The subtitles never sit under the controls (TV photo, 24 Kasım): while the controls show they
     * rise softly above them, and come back down to their place when the controls fade.
     */
    private fun placeSubtitles() {
        val foot = infoFoot ?: return
        val h = frame.height
        val low = maxOf(SUBTITLE_LOW, prompter.lift)
        val top = foot.top + if (trayOpen) ui.u(TRAY_REST) else 0
        val target = if (info.alpha > 0.05f && h > 0 && foot.height > 0)
            ((h - top).toFloat() / h + 0.02f).coerceIn(low, 0.8f) else low
        if (kotlin.math.abs(target - subtitleLift) < 0.005f) return
        subtitleAnim?.cancel()
        subtitleAnim = android.animation.ValueAnimator.ofFloat(subtitleLift, target).apply {
            duration = if (Fx.lite) 0L else 350L
            addUpdateListener {
                subtitleLift = it.animatedValue as Float
                captions.setBottomPaddingFraction(subtitleLift)
            }
            start()
        }
    }

    /** Asks the player where it is ("72.4|150.2|1") and moves the bar, the knob and the times. */
    private fun readTime() {
        if (nativeMode) {
            val p = exo ?: return
            val own = ownFrame(p) ?: 0L..p.duration
            showTime((p.currentPosition - own.first).coerceAtLeast(0L) / 1000.0, (own.last - own.first) / 1000.0)
            return
        }
        val w = web ?: return
        w.evaluateJavascript("place()") { r ->
            val parts = r?.trim('"')?.split('|') ?: return@evaluateJavascript
            if (parts.size < 3) return@evaluateJavascript
            val now = parts[0].toDoubleOrNull() ?: return@evaluateJavascript
            val all = parts[1].toDoubleOrNull() ?: return@evaluateJavascript
            val from = parts.getOrNull(3)?.toDoubleOrNull() ?: 0.0
            showTime((now - from).coerceAtLeast(0.0), all - from)
        }
    }

    private fun showTime(now: Double, all: Double) {
        if (all <= 0) return
        progress = (now / all).toFloat().coerceIn(0f, 1f)
        // While skipping, the tip keeps where it goes and by how much ("1:12  ·  +10 sn").
        if (tip.alpha == 0f) tip.text = clock(now)
        timeNow.text = clock(now)
        // As under the film player's bar: what is left, in the film's colour.
        timeLeft.text = clock(all - now) + " kaldı"
        placeKnob()
    }

    private fun placeKnob() {
        val wTrack = track.width.toFloat()
        if (wTrack <= 0f) return
        barFill.scaleX = progress
        val x = wTrack * progress
        knob.translationX = x - knob.width / 2f
        tip.translationX = (x - tip.width / 2f).coerceIn(0f, wTrack - tip.width)
    }

    private fun clock(sec: Double): String {
        val s = sec.toInt().coerceAtLeast(0)
        return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }

    // ---------- Keys ----------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val back = event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE
        if (event.action == KeyEvent.ACTION_DOWN) flowAlone = 0
        // Kırmızı tuş: the film into Listem (or out), as on the screensaver; the trailer goes on.
        if (event.keyCode == KeyEvent.KEYCODE_PROG_RED) {
            val p = film() ?: return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val added = SaverMemory.toggleList(prefs, p)
                Glass.toast(this, SaverMemory.said(p, added))
                listLabel?.invoke()
            }
            return true
        }
        // The end card has buttons: the remote moves between them; Geri closes.
        if (endCard != null) {
            if (back) {
                if (event.action == KeyEvent.ACTION_DOWN) close()
                return true
            }
            // The volume is not a choice: the next one still comes by itself.
            val volume = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
            if (event.action == KeyEvent.ACTION_DOWN && !volume && countdown != null) {
                stopCountdown()
                countdownStopped?.invoke()
                keepAwake(false)
            }
            return super.dispatchKeyEvent(event)
        }
        if (castPanel != null && back) {
            if (event.action == KeyEvent.ACTION_DOWN) hideCast()
            return true
        }
        // ⓘ: the film's details and buttons come up; pressed again, they go.
        if (event.keyCode == KeyEvent.KEYCODE_INFO) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && castPanel == null) {
                if (onButtons) leaveButtons() else if (buttons.childCount > 0) enterButtons() else showInfo()
            }
            return true
        }
        // On the buttons (▲): left and right move between them, OK presses, ▼ or Geri go back to the trailer.
        if (onButtons) {
            if (back || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (event.action == KeyEvent.ACTION_DOWN) leaveButtons()
                return true
            }
            if (event.action == KeyEvent.ACTION_DOWN) showInfo()
            // Left and right step from button to button by hand: the buttons change width as they
            // open and close, and Android's own search sometimes found nothing to the right then,
            // so one press did not move (TV photo, 25 Kasım: "uzun basmam gerekiyor").
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val kids = (0 until buttons.childCount).map { buttons.getChildAt(it) }
                        .filter { it.visibility == View.VISIBLE && it.isFocusable }
                    val at = kids.indexOfFirst { it.hasFocus() || it.isFocused }
                    val next = kids.getOrNull(at + if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1)
                    next?.requestFocus()
                }
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        if (event.action != KeyEvent.ACTION_DOWN) {
            return event.keyCode != KeyEvent.KEYCODE_BACK || super.dispatchKeyEvent(event)
        }
        // Held arrows skip faster, in the film player's own steps: 10, 20, 30, then 60 seconds a press.
        val step = (com.nuvio.tv.ui.screens.player.PlayerScrubRates.stepMsForKeyRepeat(event.repeatCount) / 1000L).toInt()
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
                // A held OK does not flicker between play and pause (as in the film player).
                if (event.repeatCount > 0) return true
                if (nativeMode) exo?.let { if (it.playWhenReady) pauseNative() else it.playWhenReady = true }
                else web?.evaluateJavascript("toggle()", null)
            }
            // Play and Pause keys only play or only pause, as in the film player.
            KeyEvent.KEYCODE_MEDIA_PLAY ->
                if (nativeMode) exo?.playWhenReady = true else web?.evaluateJavascript("playNow()", null)
            KeyEvent.KEYCODE_MEDIA_PAUSE ->
                if (nativeMode) pauseNative() else web?.evaluateJavascript("pauseNow()", null)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> skip(-step)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> skip(step)
            KeyEvent.KEYCODE_DPAD_UP -> if (buttons.childCount > 0) { enterButtons(); return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT -> if (list.size > 1 && at < list.size - 1) {
                // Passed by before it opened: not a trailer that would not play.
                flowMisses = -1
                nextTrailer()
                return true
            } else return super.dispatchKeyEvent(event)
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> return super.dispatchKeyEvent(event)
            else -> return super.dispatchKeyEvent(event)
        }
        showInfo()
        return true
    }

    private fun enterButtons() {
        guide.hide(quick = true)
        onButtons = true
        setButtonsFocusable(true)
        showInfo()
        setTray(true)
        buttons.getChildAt(0)?.requestFocus()
    }

    private fun leaveButtons() {
        onButtons = false
        currentFocus?.clearFocus()
        setButtonsFocusable(false)
        setTray(false)
        handler.removeCallbacks(hideInfo)
        handler.post(hideInfo)
    }

    /** A round glass button named below it (HomeLook), in the film's colour when chosen. */
    private fun roundButton(label: String, icon: Int, go: () -> Unit): LinearLayout {
        val b = HomeLook.round(ui, this, label, icon) { filmTint }
        b.setOnClickListener { go() }
        return b
    }

    /** The upper floor (story and buttons) slides up or down. */
    private fun setTray(open: Boolean) {
        if (open == trayOpen) return
        trayOpen = open
        val ease = android.view.animation.DecelerateInterpolator(2.2f)
        tray.animate().cancel()
        if (open) {
            tray.visibility = View.VISIBLE
            tray.alpha = 0f
            tray.translationY = ui.uf(TRAY_REST + 46)
            tray.animate().alpha(1f).translationY(ui.uf(TRAY_REST)).setDuration(if (Fx.lite) 0L else 380L).setInterpolator(ease).start()
            veil.to(Shades.TRAILER_WORDS, 1f, if (Fx.lite) 0L else 380L)
            mini.animate().alpha(0f).setDuration(D.FAST).start()
            chevron.animate().alpha(0f).setDuration(D.FAST).start()
        } else {
            tray.animate().alpha(0f).translationY(ui.uf(TRAY_REST + 34)).setDuration(if (Fx.lite) 0L else 260L)
                .withEndAction { if (!trayOpen) tray.visibility = View.GONE }.start()
            veil.to(Shades.TRAILER_WORDS, 0f, if (Fx.lite) 0L else 260L)
            fillMini()
            mini.animate().alpha(1f).setDuration(D.MED).start()
            chevron.animate().alpha(if (buttons.childCount > 0) 0.7f else 0f).setDuration(D.MED).start()
        }
    }

    /** The small logo (or name) on the lower floor, from the film's. */
    private fun fillMini() {
        val logo = filmLogo()
        if (logo != null) HomeLook.logo(miniLogo, logo, ui, 330, 110, 18_000)
        miniLogo.visibility = if (logo != null) View.VISIBLE else View.GONE
        miniTitle.text = film()?.title ?: infoTitle.text
        miniTitle.visibility = if (logo == null) View.VISIBLE else View.GONE
    }

    private fun skip(s: Int) {
        if (nativeMode) {
            val p = exo ?: return
            // Its length is not known yet: a jump now would begin it again.
            if (p.duration <= 0) return
            val own = ownFrame(p) ?: 0L..p.duration
            val last = (own.last - 1000L).coerceAtLeast(own.first)
            val next = (p.currentPosition + s * 1000L).coerceIn(own.first, last)
            p.seekTo(next)
            skipped(s, (next - own.first) / 1000.0)
            return
        }
        // The page itself says where that led (it was counted here from 0:00, wherever the trailer was).
        val of = id
        web?.evaluateJavascript("seek($s);place()") { r ->
            val parts = r?.trim('"')?.split('|') ?: return@evaluateJavascript
            val to = parts.getOrNull(0)?.toDoubleOrNull() ?: return@evaluateJavascript
            if (of == id && !nativeMode && !done) skipped(s, (to - (parts.getOrNull(3)?.toDoubleOrNull() ?: 0.0)).coerceAtLeast(0.0))
        }
    }

    /** The trailer went [s] seconds on (or back), to [to]. */
    private fun skipped(s: Int, to: Double) {
        skipSum += s
        // How far, only over the knob (as the film player): nothing in the middle of the picture.
        handler.removeCallbacks(skipEnd)
        handler.postDelayed(skipEnd, 900)
        tip.text = clock(to) + "  ·  " + (if (skipSum >= 0) "+" else "−") + Math.abs(skipSum) + " sn"
        tip.animate().cancel()
        tip.alpha = 1f
        // At the bar's start the time stands where the film's small name is: one at a time (25 Aralık).
        mini.animate().cancel()
        mini.alpha = 0f
        knob.animate().cancel()
        knob.alpha = 1f
        handler.removeCallbacks(scrubDone)
        handler.postDelayed(scrubDone, 1500)
        handler.removeCallbacks(hideInfo)
        handler.postDelayed(hideInfo, 1800)
    }

    // ---------- Film actions ----------

    /** The film of the trailer on screen, when it is known. */
    private fun film(): Pick? = films.firstOrNull {
        it.trailer == id || it.trailers.any { v -> v.key == id } || StreailerTrailers.cached(it)?.key == id
    }

    /** The trailer on screen came from the trailer add-on (Streailer), not from the film list. */
    private fun fromAddon(p: Pick?): Boolean =
        p != null && p.trailers.none { it.key == id } && p.trailer != id && StreailerTrailers.cached(p)?.key == id

    /** Trailer keys of the add-on that would not play here: the film's own trailer plays instead. */
    private val addonBad = HashSet<String>()

    /**
     * The coming episode's trailer this page was opened for, else empty. No other one takes its place when it does not
     * play here: Eşref Tek's first trailer came up as its 3rd episode's (kullanıcı, 28 Aralık). The embedded player is
     * tried, then the YouTube app, both with this very video.
     */
    private var episodeVideo = ""

    /** Trailers that would not play on this page (neither player): not tried again. */
    private val triedBad = HashSet<String>()

    /**
     * The trailer on screen will not play at all: the same film's next best trailer starts (the
     * add-on's failed one gives way to the film's own, then its other trailers), so a marathon
     * does not skip the film (TV, 25 Kasım). False when the film has nothing else to try.
     */
    private fun tryOtherTrailer(): Boolean {
        if (id == episodeVideo) return false
        val p = film() ?: return false
        if (done) return false
        triedBad.add(id)
        if (fromAddon(p)) {
            addonBad.add(id)
            StreailerTrailers.markBad(p, id)
        }
        val bad = triedBad + addonBad
        val next = StreailerTrailers.choose(p, StreailerTrailers.cached(p), bad).takeIf { it !in bad }
            ?: p.trailers.firstOrNull { it.key !in bad && ID.matches(it.key) && AppleTrailers.open(it.key) }?.key
            ?: return false
        if (!ID.matches(next)) return false
        id = next
        shownSource = null
        playing = false
        startTrailer(0)
        handler.removeCallbacks(giveUp)
        handler.postDelayed(giveUp, 15000)
        return true
    }

    /**
     * The add-on's trailer [p] could not play: forgotten, and the film's own trailer starts in
     * LeXia's player. False when there is nothing else to try (the usual fallback carries on).
     */
    private fun leaveAddonTrailer(p: Pick?): Boolean {
        if (p == null || !fromAddon(p) || done) return false
        addonBad.add(id)
        StreailerTrailers.markBad(p, id)
        val next = StreailerTrailers.choose(p, null, addonBad)
        if (next == id || !ID.matches(next)) return false
        id = next
        shownSource = null
        playing = false
        startTrailer(0)
        handler.removeCallbacks(giveUp)
        handler.postDelayed(giveUp, 15000)
        return true
    }

    /**
     * The trailer on screen is anyone's upload (TV, 17 Aralık: "hayran videosu istemiyorum"): never
     * played. The film's own trailer, its next one, or its official one asked of TMDB; only then
     * nothing (22 Aralık: the page closed without asking).
     */
    private fun leaveUnofficial() {
        // Kept before the add-on's answer is forgotten: a film with no list of its own is known only by it.
        val p = film()
        if (leaveAddonTrailer(p) || anotherTrailer()) return
        handler.removeCallbacks(giveUp)
        if (p == null || !askedOfficial.add(p.key)) {
            noOfficialTrailer()
            return
        }
        val was = id
        finder.execute {
            val full = StreailerTrailers.official(p)
            runOnUiThread {
                if (done || isFinishing || isDestroyed || id != was) return@runOnUiThread
                // The very video turned down may be in TMDB's list: official after all, not barred.
                val bad = triedBad + addonBad - was
                val next = full?.let { StreailerTrailers.choose(it, null, bad) }?.takeIf { ID.matches(it) && it !in bad }
                if (full == null || next == null) {
                    noOfficialTrailer()
                    return@runOnUiThread
                }
                films = films.map { if (it.key == p.key) full else it }
                id = next
                shownSource = null
                playing = false
                bindFilm()
                startTrailer(0)
                handler.removeCallbacks(giveUp)
                handler.postDelayed(giveUp, 15000)
            }
        }
    }

    /** Films whose official trailer was asked of TMDB on this page: once each. */
    private val askedOfficial = HashSet<String>()

    private fun noOfficialTrailer() {
        // A marathon goes on with its next film.
        if (at < list.size - 1) {
            nextTrailer()
            return
        }
        Glass.toast(this, "Resmî fragman bulunamadı")
        finish()
    }

    private fun releasePhase(p: Pick): TrailerReleasePhase =
        trailerReleasePhase(p.release.takeIf { it.isNotEmpty() }?.let(Episodes::daysUntil))

    private fun upcoming(p: Pick) = releasePhase(p) == TrailerReleasePhase.UPCOMING

    /**
     * The film is only in cinemas: on the "Sinemada" list, or out in the last two months with no
     * platform and no digital release yet; and never played here (no source was found for it).
     */
    private fun inCinemas(p: Pick): Boolean {
        if (p.isSeries) return false
        val store = MediaPlaybackStore(this)
        if (store.last(p.key).isNotBlank() || store.isAvailable(p.key)) return false
        if (Cinemas.state(p) == "now") return true
        val d = p.release.takeIf { it.isNotEmpty() }?.let(Episodes::daysUntil) ?: return false
        val digitalOut = p.digital.takeIf { it.isNotEmpty() }?.let(Episodes::daysUntil)?.let { it <= 0 } ?: false
        return d in -60..0 && p.provider.isEmpty() && p.where.isEmpty() && !digitalOut
    }

    /** "Listeme ekle" (or, before its release, "Çıkınca haber ver"), as a round button that switches. */
    private var listLabel: (() -> Unit)? = null

    private fun listButton(p: Pick): LinearLayout {
        lateinit var b: LinearLayout
        fun label() {
            if (upcoming(p)) {
                val on = prefs.isReminded(p)
                HomeLook.relabel(b, if (on) "Haber verilecek" else "Çıkınca haber ver", if (on) R.drawable.ic_check else R.drawable.ic_bell)
            } else {
                val on = prefs.watchlist.any { it.key == p.key }
                HomeLook.relabel(b, if (on) "Listemde" else "Listeme ekle", if (on) R.drawable.ic_check else R.drawable.ic_plus)
            }
        }
        b = roundButton("", R.drawable.ic_plus) {
            if (upcoming(p)) {
                if (prefs.isReminded(p)) prefs.dropReminder(p)
                else {
                    prefs.reminders = prefs.reminders + p
                    Glass.toast(this, "Vizyona girdiği gün ana ekranda haber vereceğim")
                }
            } else {
                val l = prefs.watchlist
                prefs.watchlist = if (l.any { it.key == p.key }) l.filter { it.key != p.key } else listOf(p) + l
            }
            label()
        }
        listLabel = { label() }
        label()
        return b
    }

    private fun pausePlayer() {
        if (nativeMode) pauseNative()
        else web?.evaluateJavascript("pauseNow()", null)
    }

    /** The film's page; the trailer stops while it is open. */
    private fun details(p: Pick) {
        pausePlayer()
        DetailActivity.open(this, p, full = true)
    }

    // ---------- End ----------

    // ---------- Fragmandan filme tek adım (21 Aralık) ----------

    /** One quiet search at a time, behind the trailer. */
    private val sourceWorker = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "lexia-trailer-sources").apply { priority = Thread.MIN_PRIORITY }
    }
    private var sourcesFor = ""
    /** What the search found for [sourcesFor]: the end card's line and its colour; null while searching or with nothing. */
    private var sourceNote: Pair<String, Int>? = null
    private var endStatus: TextView? = null

    /**
     * While the trailer plays, the film's sources are looked for quietly (12 s in, so the trailer's
     * own start has the connection to itself); the end card then says the film is ready, gold
     * "LeXia Referans" when one plays at its very best here, and İzle starts at once with them.
     * Only a released film not only in cinemas, not in light mode, and only with a source add-on.
     */
    private fun prepareSources(p: Pick) {
        if (p.key == sourcesFor) return
        sourcesFor = p.key
        sourceNote = null
        if (Fx.lite || p.isSeries || p.id <= 0 || upcoming(p) || inCinemas(p)) return
        val want = p.key
        val tv = TvAbility.of(this)
        val app = applicationContext
        val min = prefs.playMinRes
        handler.postDelayed({
            if (isFinishing || sourcesFor != want) return@postDelayed
            try {
                sourceWorker.execute {
                    if (sourcesFor != want) return@execute
                    if (!(try { Housekeeping.hasSources(app) } catch (_: Exception) { false })) return@execute
                    val found = try { Housekeeping.findSources(app, p) } catch (_: Exception) { emptyList() }
                    val playable = found.count { it.tags.troubleOn(tv).isEmpty() && !it.tags.cinemaCopy && !it.tags.belowMin(min) }
                    val reference = try { Reference.bestOf(found, p.title, tv, SourceMemory(app)) } catch (_: Exception) { null }
                    val note = when {
                        reference != null -> "LeXia Referans  ·  ${Reference.line(reference.tags)}" to QualityBadges.Tint.GOLD.idle
                        playable > 0 -> "İzlemeye hazır  ·  $playable kaynak" to Color.parseColor("#34C759")
                        else -> null
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed || sourcesFor != want) return@runOnUiThread
                        sourceNote = note
                        showSourceNote()
                    }
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) {
            }
        }, SOURCES_AFTER_MS)
    }

    /** The end card's line about the film's sources, when there is something good to say. */
    private fun showSourceNote() {
        val v = endStatus ?: return
        val (text, color) = sourceNote ?: return
        v.text = text
        v.setTextColor(color)
        if (v.visibility != View.VISIBLE) {
            v.alpha = 0f
            v.visibility = View.VISIBLE
            v.animate().alpha(1f).setDuration(D.MED.toLong()).start()
        }
    }

    /** The trailer is over: the film's picture dimmed, what to do next and, in a marathon, the next one in 5 s. */
    private fun showEnd() {
        guide.hide(quick = true)
        if (done || endCard != null) return
        prefs.trailerAt = prefs.trailerAt - id
        waitOver()
        prompter.stop()
        // The flow goes straight on; after many trailers with no key pressed it waits here instead.
        if (flowTurning) return
        if (flow != null && at < list.size - 1 && ++flowAlone < TrailerFlow.ALONE) {
            flowTurning = true
            hideCast()
            shieldTo(1f)
            handler.post { if (!isFinishing && flowTurning) nextTrailer() }
            return
        }
        hideCast()
        handler.removeCallbacks(hideInfo)
        info.animate().alpha(0f).setDuration(D.MED).start()
        shieldTo(1f)
        val box = FrameLayout(this)
        val p = film()
        // Keep the film artwork as the emotional anchor of the end card.
        if (p != null && p.backdrop.isNotEmpty()) {
            val img = ImageView(this)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            img.alpha = 0f
            box.addView(img, ui.fl(ui.match, ui.match))
            Thread {
                val b = screenPicture(p.backdrop)
                runOnUiThread {
                    if (b != null && !isFinishing) {
                        img.setImageBitmap(b)
                        img.animate().alpha(0.42f).setDuration(D.SLOW).start()
                    }
                }
            }.start()
        }
        val shade = View(this)
        shade.background = HomeLook.rightShade(ui)
        box.addView(shade, ui.fl(ui.match, ui.match))

        // As the home screen's film (HomeLook): the words centred on the right, the name in the film's light.
        val card = ui.vbox()
        card.gravity = Gravity.CENTER_HORIZONTAL
        card.clipChildren = false
        card.clipToPadding = false
        val head = ui.label(if (flow != null) "FRAGMAN AKIŞI  ·  BU FRAGMAN SONA ERDİ" else if (list.size > 1 && at + 1 < list.size) "MARATON  ·  ${at + 1} / ${list.size}  ·  BU FRAGMAN SONA ERDİ" else "FRAGMAN SONA ERDİ", barColor)
        card.addView(head, ui.ll(ui.wrap, ui.wrap))
        // The film's own logo, as large as on the home screen; its name when it has none.
        val logo = filmLogo()
        val image = ImageView(this)
        image.visibility = if (logo != null) View.VISIBLE else View.GONE
        card.addView(image, ui.ll(ui.wrap, ui.wrap, top = 24))
        if (logo != null) HomeLook.logo(image, logo, ui, 700, 190, 110_000)
        endLogo = image
        val t = ui.text(p?.title ?: currentTitle, 84, C.TEXT, 800)
        t.visibility = if (logo != null) View.GONE else View.VISIBLE
        t.letterSpacing = -0.02f
        t.maxWidth = ui.u(END_WIDE)
        t.maxLines = 2
        t.ellipsize = TextUtils.TruncateAt.END
        t.gravity = Gravity.CENTER
        HomeLook.tintTitle(t, filmTint)
        endTitle = t
        card.addView(t, ui.ll(ui.wrap, ui.wrap, top = 10))
        p?.tagline?.takeIf { it.isNotBlank() }?.let { line ->
            val tag = ui.text(line, 28, C.TEXT, 400)
            tag.gravity = Gravity.CENTER
            tag.maxLines = 2
            tag.ellipsize = TextUtils.TruncateAt.END
            tag.alpha = 0.9f
            tag.setShadowLayer(ui.uf(18), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
            card.addView(tag, ui.ll(ui.wrap, ui.wrap, top = if (logo != null) 24 else 14))
        }
        if (p != null) {
            val facts = ui.hbox()
            fillFacts(facts, p, ui.u(END_WIDE))
            card.addView(facts, ui.ll(ui.wrap, ui.wrap, top = 20))
        }

        if (p != null) {
            val releaseStatus = when (releasePhase(p)) {
                TrailerReleasePhase.UPCOMING -> "Vizyona girdiğinde LeXia'da haber vereyim mi?"
                TrailerReleasePhase.RELEASES_TODAY -> "Film bugün vizyona giriyor."
                TrailerReleasePhase.PAST_OR_UNKNOWN -> ""
            }
            if (releaseStatus.isNotEmpty()) card.addView(ui.text(releaseStatus, 24, C.TEXT2, 500), ui.ll(ui.wrap, ui.wrap, top = 18))
        }

        // Ready to watch, or gold LeXia Referans: what the quiet search behind the trailer found.
        val status = ui.label("")
        status.letterSpacing = 0.12f
        status.gravity = Gravity.CENTER
        status.visibility = View.GONE
        card.addView(status, ui.ll(ui.wrap, ui.wrap, top = 22))
        endStatus = status
        if (p != null && p.key == sourcesFor) showSourceNote()

        val row = ui.hbox()
        row.clipChildren = false
        row.clipToPadding = false
        row.gravity = Gravity.TOP
        fun round(b: View) = row.addView(b, ui.ll(ui.wrap, ui.wrap, left = 8, right = 8))
        endPlay = null
        if (p != null) {
            // Streaming/source discovery stays inside LeXia; no external platform is shown.
            if (!upcoming(p) && !inCinemas(p) && p.id > 0) {
                val watch = HomeLook.play(ui, this, "İzle") { filmTint }
                watch.setOnClickListener { toFilm(p) }
                endPlay = watch
                row.addView(watch, ui.ll(ui.wrap, ui.u(76), right = 14))
            }
            // Not watching now: it goes on the list (or, before its release, a reminder) from here.
            round(listButton(p))
        }
        round(roundButton("Tekrar izle", R.drawable.ic_replay) { replay() })
        if (p != null) round(roundButton("Detaylar", R.drawable.ic_info) { details(p) })
        round(roundButton("Kapat", R.drawable.ic_close) { close() })
        card.addView(row, ui.ll(ui.wrap, ui.wrap, top = 44))
        val lp = ui.fl(ui.u(END_WIDE), ui.wrap, Gravity.CENTER_VERTICAL or Gravity.END)
        lp.rightMargin = ui.u(120)
        box.addView(card, lp)

        // Marathon's five-second up-next countdown remains independent of the end-card actions.
        val next = at + 1
        if (list.size > 1 && next < list.size) {
            box.addView(upNext(next), run {
            val l = ui.fl(ui.u(480), ui.wrap, Gravity.BOTTOM or Gravity.START)
            l.leftMargin = ui.u(110)
            l.bottomMargin = ui.u(120)
            l
            })
        }
        frame.addView(box, ui.fl(ui.match, ui.match))
        endCard = box
        // Only the marathon goes on by itself.
        keepAwake(countdown != null)
        card.alpha = 0f
        card.translationY = ui.uf(30)
        box.alpha = 0f
        box.animate().alpha(1f).setDuration(D.MED).start()
        card.animate().alpha(1f).translationY(0f).setStartDelay(D.FAST.toLong())
            .setDuration(D.SLOW).setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
        // The primary action is always the first focus target for the TV remote.
        row.getChildAt(0)?.requestFocus()
    }

    /** "SIRADAKİ FRAGMAN" card with a five-second ring. */
    private fun upNext(next: Int): View {
        val box = ui.vbox()
        box.isFocusable = true
        box.isClickable = true
        val glass = ui.glass(Color.argb(160, 20, 20, 26), 24, 2)
        box.background = glass
        box.clipToOutline = true
        val pic = FrameLayout(this)
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.setBackgroundColor(Color.parseColor("#1C2A3A"))
        pic.addView(img, ui.fl(ui.match, ui.match))
        val ring = Ring(this, barColor)
        val rlp = ui.fl(ui.u(64), ui.u(64), Gravity.BOTTOM or Gravity.END)
        rlp.setMargins(0, 0, ui.u(18), ui.u(18))
        pic.addView(ring, rlp)
        box.addView(pic, ui.ll(ui.match, ui.u(270)))
        val txt = ui.vbox()
        txt.setPadding(ui.u(24), ui.u(20), ui.u(24), ui.u(24))
        val kind = ui.label("SIRADAKİ FRAGMAN")
        txt.addView(kind)
        val nt = ui.text(titles.getOrElse(next) { "" }, 28, C.TEXT, 700)
        nt.maxLines = 1
        nt.ellipsize = TextUtils.TruncateAt.END
        txt.addView(nt, ui.ll(ui.match, ui.wrap, top = 6))
        val left = ui.text("5 saniye içinde başlıyor", 18, C.TEXT2, 500)
        txt.addView(left, ui.ll(ui.wrap, ui.wrap, top = 6))
        val action = ui.text("OK  ·  HEMEN GEÇ", 16, C.TEXT, 700)
        action.letterSpacing = 0.08f
        txt.addView(action, ui.ll(ui.wrap, ui.wrap, top = 12))
        box.addView(txt)
        films.firstOrNull { it.trailer == list[next] || it.trailers.any { v -> v.key == list[next] } }?.backdrop?.takeIf { it.isNotEmpty() }?.let { path ->
            Thread {
                val b = Net.bitmap("https://image.tmdb.org/t/p/w780$path", ui.u(480), true)
                runOnUiThread { if (b != null && !isFinishing) img.setImageBitmap(b) }
            }.start()
        }
        box.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.04f, 20)
            box.background = if (f) ui.round(Color.argb(230, 255, 255, 255), 24, 1, Color.argb(40, 255, 255, 255)) else glass
            for (tv in listOf(nt, action)) tv.setTextColor(if (f) C.INK else C.TEXT)
            for (tv in listOf(kind, left)) tv.setTextColor(if (f) C.INK2 else C.TEXT2)
        }
        box.setOnClickListener { stopCountdown(); nextTrailer() }
        if (flow != null) {
            // Nobody touched the remote for a long while: no countdown, it waits.
            ring.visibility = View.GONE
            left.text = "Hazır olduğunda devam et"
            return box
        }
        countdownStopped = {
            ring.visibility = View.GONE
            left.text = "Hazır olduğunda devam et"
        }
        var s = 5
        val r = object : Runnable {
            override fun run() {
                ring.fraction = s / 5f
                left.text = if (s > 0) "$s saniye içinde başlıyor" else "Başlıyor…"
                if (s <= 0) { nextTrailer(); return }
                s--
                handler.postDelayed(this, 1000)
            }
        }
        countdown = r
        handler.post(r)
        return box
    }

    private fun stopCountdown() {
        countdown?.let { handler.removeCallbacks(it) }
        countdown = null
    }

    /** The viewer took over: the card no longer says that it starts by itself. */
    private var countdownStopped: (() -> Unit)? = null

    private fun removeEnd() {
        stopCountdown()
        countdownStopped = null
        endCard?.let { frame.removeView(it) }
        endCard = null
        endPlay = null
        endTitle = null
        endLogo = null
        endStatus = null
    }

    private fun replay() {
        removeEnd()
        playing = false
        // The end card had its own list button: the controls' one says now how it stands.
        bindFilm()
        shieldTo(1f)
        startTrailer(0)
    }

    /** Marathon: the next trailer in the same player. */
    private fun nextTrailer() {
        guide.hide(quick = true)
        if (done) return
        flowTurning = false
        removeEnd()
        if (at >= list.size - 1) {
            close()
            return
        }
        if (flow != null) {
            // One after another would not open (no internet, YouTube refusing): it stops.
            if (!flowPlayed && ++flowMisses >= TrailerFlow.MISSES) {
                Glass.toast(this, "Fragmanlar şu an açılmıyor")
                close()
                return
            }
            // What was shown rests a week in the flow and on the screensaver.
            if (flowPlayed) film()?.let { p -> Perf.later("flow-seen-${p.key}") { SaverMemory.mark(prefs, p.key, cut = false) } }
            flowPlayed = false
        }
        if (onButtons) leaveButtons()
        // The last film's cast does not stand over the next one.
        hideCast()
        at++
        id = list[at]
        shownSource = null
        playing = false
        paused = false
        shieldTo(1f)
        currentTitle = titles.getOrElse(at) { "" }
        progress = 0f
        placeKnob()
        bindFilm()
        showWait(if (flow != null) "Sıradaki fragman" else "Sıradaki fragman  ·  ${at + 1} / ${list.size}")
        startTrailer(0)
        handler.removeCallbacks(giveUp)
        handler.postDelayed(giveUp, 15000)
    }

    /** The flow's next handful, asked for in the background when only a few are left before the end. */
    private fun fillFlow() {
        val source = flow ?: return
        if (flowFilling || list.size - at > 5 || source.dry) return
        flowFilling = true
        Thread({
            Perf.belowScreen()
            val more = try { source.next(6) } catch (_: Throwable) { emptyList() }.filter { ID.matches(it.trailer) }
            runOnUiThread {
                flowFilling = false
                if (isFinishing || isDestroyed || more.isEmpty()) return@runOnUiThread
                val wasLast = at >= list.size - 1
                // Only the films lately on screen are kept, not the whole evening's.
                films = films.takeLast(30) + more
                list = list + more.map { bestTrailer(it) }
                titles = titles + more.map { it.title }
                if (wasLast && !onButtons && endCard == null) bindFilm()
            }
        }, "lexia-flow").apply { isDaemon = true }.start()
    }

    /** The five-second ring on the next trailer's card: a white arc that empties. */
    private class Ring(ctx: Context, accent: Int) : View(ctx) {
        var fraction = 1f
            set(v) { field = v; invalidate() }
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 0, 0, 0) }
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.argb(70, 255, 255, 255) }
        private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = accent; strokeCap = Paint.Cap.ROUND }
        private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        private val r = RectF()

        override fun onDraw(c: Canvas) {
            val s = width.toFloat()
            val st = s * 0.08f
            track.strokeWidth = st
            arc.strokeWidth = st
            r.set(st, st, s - st, s - st)
            c.drawCircle(s / 2, s / 2, s / 2 - st / 2, bg)
            c.drawArc(r, 0f, 360f, false, track)
            c.drawArc(r, -90f, 360f * fraction, false, arc)
            num.textSize = s * 0.36f
            c.drawText(Math.round(fraction * 5).toString(), s / 2, s / 2 + num.textSize * 0.36f, num)
        }
    }

    /** Could not be played here: the YouTube app, once, then this screen closes. */
    private fun fallBack() {
        if (done) return
        // Before leaving for the YouTube app: another trailer of the same film.
        if (tryOtherTrailer()) return
        done = true
        youtube(this, id)
        finish()
    }

    /** Sound falls, the curtain closes, then the screen goes; the place is kept for next time. */
    private fun close() {
        guide.hide(quick = true)
        if (done) return
        done = true
        savePlace()
        // The sound fades, then the player is let go before the page leaves, so the home screen
        // comes back smoothly instead of waiting on a black screen while the video shuts down.
        // Geri closes it as a cinema would: the curtains meet over the picture while the sound fades,
        // and only then the page goes (a sudden black screen looked like a fault, TV 24 Kasım).
        val slow = !Fx.lite
        if (nativeMode) fadeVolume(0f, if (slow) 380 else 250) else web?.evaluateJavascript("fadeTo(0,${if (slow) 380 else 250})", null)
        if (slow) {
            info.animate().cancel()
            info.animate().alpha(0f).setDuration(200).start()
            pauseBox.animate().cancel()
            pauseBox.animate().alpha(0f).setDuration(200).start()
            hideWait()
            for ((v, dir) in listOf(curtainTop to -1f, curtainLow to 1f)) {
                v.animate().cancel()
                v.visibility = View.VISIBLE
                if (curtainOpen || v.translationY != 0f) v.translationY = dir * v.height
                v.animate().translationY(0f).setStartDelay(0).setDuration(380)
                    .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator()).start()
            }
        }
        handler.postDelayed({
            releasePlayers()
            finish()
        }, if (slow) 420L else 120L)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        close()
    }

    /** Where the trailer was left, if it was left half way (not in the first or last seconds). */
    private fun savePlace() {
        val key = id
        fun keep(now: Double, all: Double) {
            if (all <= 0) return
            prefs.trailerAt = if (now >= 8 && now < all - 10) prefs.trailerAt + (key to now.toInt()) else prefs.trailerAt - key
        }
        if (nativeMode) {
            val p = exo ?: return
            if (nativeStarted) keep(p.currentPosition / 1000.0, (ownFrame(p)?.last ?: p.duration) / 1000.0)
            return
        }
        val w = web ?: return
        w.evaluateJavascript("place()") { r ->
            val parts = r?.trim('"')?.split('|') ?: return@evaluateJavascript
            val now = parts.getOrNull(0)?.toDoubleOrNull() ?: return@evaluateJavascript
            val all = parts.getOrNull(1)?.toDoubleOrNull() ?: return@evaluateJavascript
            keep(now, all)
        }
    }

    private val showGuide = Runnable { tryShowGuide() }

    /** The guide, once per trailer, when its facts are in and nothing else is on screen. */
    private fun tryShowGuide() {
        if (guideShownFor != id || System.currentTimeMillis() > guideDueUntil) return
        if (!playing || paused || onButtons || endCard != null || castPanel != null || done) return
        val facts = guideFacts?.takeIf { guideFactsFor == id } ?: return
        val language = when (trailerLanguage()) {
            "dub" -> "Türkçe dublaj"
            "sub" -> "Türkçe altyazılı"
            "orig" -> "Orijinal ses"
            else -> ""
        }
        val rows = ArrayList(facts)
        if (language.isNotEmpty()) rows.add(rows.indexOfFirst { it.first == "Tür" }.let { if (it < 0) minOf(1, rows.size) else it + 1 }, "Dil" to language)
        if (rows.isEmpty()) return
        guideDueUntil = 0L
        guide.show(rows, barColor)
    }

    /** Age, genre and IMDb's content warnings of [p], looked up once per trailer, off the main thread. */
    private fun loadGuideFacts(p: Pick) {
        val key = id
        if (guideFactsFor == key) return
        guideFacts = null
        guideFactsFor = key
        val app = applicationContext
        finder.execute {
            val cert = p.cert.ifBlank { try { TmdbDiscover.cert(p.kind, p.id) } catch (e: Exception) { "" } }
            val imdb = p.imdbId.ifBlank { try { MediaAddonRepository(app).imdbId(p.kind, p.id) } catch (e: Exception) { "" } }
            val warnings = try { com.nuvio.tv.LeXiaNuvio.contentWarnings(app, imdb) } catch (e: Exception) { emptyList() }
            val facts = ArrayList<Pair<String, String>>()
            if (cert.isNotEmpty()) facts.add("Yaş sınırı" to if (cert == "Genel") "Genel izleyici" else cert)
            if (p.genres.isNotEmpty()) facts.add("Tür" to p.genreWords(3))
            facts.addAll(warnings)
            runOnUiThread {
                if (isFinishing || guideFactsFor != key) return@runOnUiThread
                guideFacts = facts
                tryShowGuide()
            }
        }
    }

    /**
     * "Filmi izle": the sound falls and the curtain closes over the trailer, then the film's
     * sources open, whose player parts its own curtain: one screen flowing into the next.
     */
    private fun toFilm(p: Pick) {
        // OK twice while the curtain closed opened the film's sources twice.
        if (curtainClosedForFilm) return
        guide.hide(quick = true)
        if (Fx.lite) {
            pausePlayer()
            MediaSourcePickerActivity.open(this, p)
            return
        }
        if (nativeMode) fadeVolume(0f, 420) else web?.evaluateJavascript("fadeTo(0,420)", null)
        for ((v, dir) in listOf(curtainTop to -1f, curtainLow to 1f)) {
            v.animate().cancel()
            v.visibility = View.VISIBLE
            v.translationY = dir * v.height
            v.animate().translationY(0f).setStartDelay(0).setDuration(420)
                .setInterpolator(android.view.animation.AccelerateInterpolator(1.4f)).start()
        }
        curtainClosedForFilm = true
        handler.postDelayed({
            if (isFinishing) return@postDelayed
            pausePlayer()
            MediaSourcePickerActivity.open(this, p)
        }, 460)
    }

    /** The first time a trailer plays, the curtain parts from the middle. */
    private fun openCurtain() {
        if (curtainOpen) return
        curtainOpen = true
        if (Fx.lite) {
            curtainTop.visibility = View.GONE
            curtainLow.visibility = View.GONE
            return
        }
        for ((v, dir) in listOf(curtainTop to -1f, curtainLow to 1f)) {
            v.animate().translationY(dir * v.height).setStartDelay(450).setDuration(1100)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
        }
    }

    /** Another trailer of the same film (dubbed, subtitled, original, teaser), in the same player. */
    private fun chooseTrailer(p: Pick) {
        guide.hide(quick = true)
        val cur = p.trailers.indexOfFirst { it.key == id }
        Dialogs.list(this, "Fragmanlar", p.trailers.map { it.label to "" }, subtitle = p.title,
            icon = R.drawable.ic_film, current = cur) { i ->
            val v = p.trailers[i]
            switchTo(p, v.key, v.label)
        }
    }

    /** Plays [key] (a trailer of [p]) in place of the one on screen. */
    private fun switchTo(p: Pick, key: String, label: String) {
        run {
            val v = Video(key, label)
            if (v.key == id) return
            removeEnd()
            leaveButtons()
            // Chosen by hand: this film's trailer is not changed for a Turkish one any more.
            switchedFor.add(p.key)
            id = v.key
            shownSource = null
            playing = false
            paused = false
            shieldTo(1f)
            progress = 0f
            placeKnob()
            bindFilm()
            showWait(v.label)
            showInfo()
            startTrailer(0)
            handler.removeCallbacks(giveUp)
            handler.postDelayed(giveUp, 15000)
        }
    }

    /** "dub", "sub" or "orig" for a trailer's label (as [trailerLanguage] reads the one on screen). */
    private fun languageOfLabel(label: String): String {
        val l = label.lowercase(java.util.Locale("tr", "TR"))
        return when {
            "altyaz" in l || "subtitled" in l -> "sub"
            "dubla" in l -> "dub"
            "türkçe" in l || "turkish" in l -> "dub"
            else -> "orig"
        }
    }

    /**
     * "Ses ve Altyazı", as in the film player: on the left the sound (Türkçe dublaj, Türkçe altyazılı
     * or Orijinal, whenever the film has trailers; a language its trailers do not have says so), on
     * the right the subtitles, off or on, when the trailer has them.
     */
    private fun chooseSound(p: Pick) {
        guide.hide(quick = true)
        val byLang = LinkedHashMap<String, Pair<String, String>>()
        StreailerTrailers.cached(p)?.let { f -> byLang.getOrPut(f.language.ifBlank { "orig" }) { f.key to f.title } }
        for (v in p.trailers) byLang.getOrPut(languageOfLabel(v.label)) { v.key to v.label }
        val order = listOf("dub" to "Türkçe dublaj", "sub" to "Türkçe altyazılı", "orig" to "Orijinal ses")
        val now = trailerLanguage().let { if (it == "tr") "dub" else it.ifBlank { "orig" } }
        val sound = Dialogs.Column(
            "Ses",
            order.map { (k, name) -> name to (if (k in byLang) "" else "Bu filmde yok") },
            order.indexOfFirst { it.first == now }
        )
        val subs = if (hasSubtitles) Dialogs.Column("Altyazı", listOf("Kapalı" to "", "Açık" to ""), if (prompter.off) 0 else 1) else null
        Dialogs.columns(this, "Ses ve Altyazı", listOfNotNull(sound, subs), subtitle = p.title, icon = R.drawable.ic_cc) { c, i ->
            if (c == 1) {
                prompter.off = i == 0
                fillLabel()
                return@columns
            }
            if (order[i].first == now) return@columns
            val pick = byLang[order[i].first]
            if (pick == null) {
                Glass.toast(this, "Bu filmin ${order[i].second.lowercase(java.util.Locale("tr", "TR"))} fragmanı yok")
                return@columns
            }
            switchedFor.add(p.key)
            switchTo(p, pick.first, pick.second)
        }
    }

    /** The cast down the right side, with their photos; the trailer goes on behind. */
    private fun toggleCast(p: Pick) {
        guide.hide(quick = true)
        if (castPanel != null) {
            hideCast()
            return
        }
        val panel = ui.vbox()
        panel.setPadding(ui.u(40), ui.u(56), ui.u(40), ui.u(40))
        panel.background = ui.glass(Color.argb(ui.panelAlpha(), 0x16, 0x16, 0x1B), D.PANEL, 2)
        panel.addView(ui.label("OYUNCULAR"), ui.ll(ui.wrap, ui.wrap, bottom = 20))
        for (c in p.cast.take(7)) {
            val row = ui.hbox()
            val ph = FrameLayout(this)
            val bg = android.graphics.drawable.GradientDrawable()
            bg.shape = android.graphics.drawable.GradientDrawable.OVAL
            bg.setColor(Color.parseColor("#2A2B30"))
            ph.background = bg
            ph.clipToOutline = true
            // No photo, or not yet: their initials, as in the film player.
            val initials = ui.text(c.name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase(TR), 24, C.TEXT2, 600)
            initials.gravity = Gravity.CENTER
            ph.addView(initials, ui.fl(ui.match, ui.match))
            val img = ImageView(this)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            ph.addView(img, ui.fl(ui.match, ui.match))
            if (c.photo.isNotEmpty()) Img.load(this, "w185", c.photo, ui.u(84), img)
            row.addView(ph, ui.ll(ui.u(76), ui.u(76)))
            val t = ui.vbox()
            val n = ui.text(c.name, 22, C.TEXT, 700)
            n.maxLines = 1
            n.ellipsize = TextUtils.TruncateAt.END
            t.addView(n)
            if (c.role.isNotEmpty()) {
                val r = ui.text(c.role, 17, C.TEXT3, 500)
                r.maxLines = 1
                r.ellipsize = TextUtils.TruncateAt.END
                t.addView(r, ui.ll(ui.wrap, ui.wrap, top = 2))
            }
            row.addView(t, ui.ll(ui.match, ui.wrap, left = 18))
            panel.addView(row, ui.ll(ui.match, ui.wrap, bottom = 16))
        }
        val lp = ui.fl(ui.u(460), ui.wrap, Gravity.END or Gravity.TOP)
        lp.setMargins(0, ui.u(60), ui.u(60), 0)
        frame.addView(panel, lp)
        panel.alpha = 0f
        panel.translationX = ui.uf(60)
        panel.animate().alpha(1f).translationX(0f).setDuration(D.MED).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
        castPanel = panel
    }

    private fun hideCast() {
        val p = castPanel ?: return
        castPanel = null
        p.animate().alpha(0f).translationX(ui.uf(60)).setDuration(D.FAST).withEndAction { frame.removeView(p) }.start()
    }

    /** The bar and its knob take the film's own colour, softened toward white. */
    private fun filmColor(p: Pick) {
        barColor = Color.WHITE
        filmTint = 0
        applyAccent()
        if (p.backdrop.isEmpty()) return
        val key = id
        Thread {
            val b = Net.bitmap("https://image.tmdb.org/t/p/w300" + p.backdrop, 300, true)
            val c = b?.let { Fx.accent(it) } ?: 0
            val soft = if (Fx.lite) null else b?.let { TrailerAmbience.glow(it) }
            runOnUiThread {
                if (isFinishing || key != id) return@runOnUiThread
                barColor = if (c == 0) Color.WHITE else Fx.blend(c, Color.WHITE, 0.3f)
                filmTint = c
                applyAccent()
                soft?.let { glow.setImageBitmap(it) }
            }
        }.start()
    }

    private fun applyAccent() {
        barFill.background = ui.round(barColor, 4)
        knob.background = ui.round(barColor, 13, 6, Color.argb(50, 255, 255, 255))
        infoLabel.setTextColor(barColor)
        // The film player's "kaldı" line: the film's colour, softened toward white.
        fun soft(c: Int) = (c + (255 - c) * 0.6f).toInt()
        timeLeft.setTextColor(Color.rgb(soft(Color.red(barColor)), soft(Color.green(barColor)), soft(Color.blue(barColor))))
        trayPlay?.let { HomeLook.stylePlay(ui, it, filmTint) }
        endPlay?.let { HomeLook.stylePlay(ui, it, filmTint) }
        HomeLook.tintTitle(infoTitle, filmTint)
        endTitle?.let { HomeLook.tintTitle(it, filmTint) }
    }

    override fun finish() {
        super.finish()
        // The page under it stands on the same picture, and that goes into its card.
        if (grown && !Fx.lite) overridePendingTransition(0, R.anim.lx_fade)
        else overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }

    /** The headphones are gone: it waits, as the film does ([Unplugged]). */
    private val unplugged = {
        if (!done && endCard == null) {
            if (nativeMode) { if (exo?.playWhenReady == true) pauseNative() } else web?.evaluateJavascript("pauseNow()", null)
        }
    }

    override fun onPause() {
        HeroWeb.unwatch()
        super.onPause()
        Unplugged.unfollow(unplugged)
        away = true
        // Leaving (Home, another app): stop the sound, keep the place.
        if (!done) savePlace()
        exo?.let {
            // Paused by the viewer a moment ago (its sound still going down): it stays paused.
            resumeOnReturn = nativeMode && it.playWhenReady && !softPause.busy
            it.playWhenReady = false
        }
        // The embedded player stops too (it would keep playing unseen behind Home and tire the TV).
        if (!nativeMode && !done && endCard == null) {
            resumeOnReturn = true
            web?.evaluateJavascript("window.lexiaAway=rest();", null)
        }
        web?.onPause()
        if (isFinishing) web?.loadUrl("about:blank")
    }

    override fun onResume() {
        super.onResume()
        Unplugged.follow(unplugged)
        if (curtainClosedForFilm) {
            curtainClosedForFilm = false
            fadeVolume(shownSource?.level ?: 1f, 300)
            web?.evaluateJavascript("try{low=false;fadeTo(100,300);}catch(x){}", null)
            curtainOpen = false
            openCurtain()
        }
        if (nativeMode && resumeOnReturn && !done && endCard == null) exo?.playWhenReady = true
        web?.onResume()
        if (!nativeMode && resumeOnReturn && !done && endCard == null)
            web?.evaluateJavascript("if(window.lexiaAway){lexiaAway=false;goOn();}", null)
        resumeOnReturn = false
        // Put on Listem (or taken off) on the film's page meanwhile: the button says so.
        if (away) handler.post { listLabel?.invoke() }
        away = false
        if (webOnReturn) {
            webOnReturn = false
            if (!done && !isFinishing && !nativeMode && endCard == null) playInWeb(webReturnAt)
        }
    }

    /** The video and its decoder go now (on the way out), not after the page has left. */
    private fun releasePlayers() {
        handler.removeCallbacksAndMessages(null)
        prompter.stop()
        volumeFade?.cancel()
        playerView?.player = null
        exo?.let {
            it.removeListener(nativeListener)
            it.release()
        }
        exo = null
        web?.loadUrl("about:blank")
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        prompter.stop()
        finder.shutdownNow()
        sourceWorker.shutdownNow()
        volumeFade?.cancel()
        playerView?.player = null
        exo?.let {
            it.removeListener(nativeListener)
            it.release()
        }
        exo = null
        web?.let {
            (it.parent as? FrameLayout)?.removeView(it)
            it.destroy()
        }
        web = null
        super.onDestroy()
    }
}
