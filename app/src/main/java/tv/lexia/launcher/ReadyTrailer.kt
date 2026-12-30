package tv.lexia.launcher

import android.app.Activity
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import com.nuvio.tv.LeXiaTrailerSound

/**
 * The trailer of the film whose page is open, made ready behind it (kullanıcı, 29 Aralık: "ben bişey anlamayayım
 * açarken"): its address is found and its first seconds are in, so "Fragman" shows it at once. One at a time; the TV's
 * picture chip is not touched until it is shown, and it is let go when the page is left. A trailer only YouTube has, on
 * a TV YouTube gives no streams to, has its page readied instead, once the remote stands on "Fragman".
 */
@UnstableApi
internal object ReadyTrailer {
    /** How much of it is fetched ahead: enough to start at once, light on the line and the memory. */
    private const val AHEAD_US = 8_000_000L
    /** Its address may have gone stale by then: found again when it is asked for. */
    private const val GOOD_MS = 10 * 60_000L

    class Held(val key: String, val height: Int, val hdr: Boolean, val source: TrailerSource, val exo: ExoPlayer, private val hold: Hold) {
        val at = System.currentTimeMillis()
        fun open() { hold.open = true }
    }

    /** YouTube's page with [key] in it, not playing. */
    class HeldWeb(val key: String, val view: WebView, val tube: TubeInside?, val context: MutableContextWrapper) {
        val at = System.currentTimeMillis()
        /** Its page is there and hears what it is told ([TrailerWebPage]: "l"). */
        @Volatile var hears = false
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = java.util.concurrent.ThreadPoolExecutor(
        1, 1, 30L, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue(1),
        { r -> Thread(r, "lexia-trailer-ready").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } },
        java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy()
    ).apply { allowCoreThreadTimeOut(true) }

    private var turn = 0
    /** What is being made ready, or is ready: film and trailer. */
    private var wanted = ""
    private var held: Held? = null
    private var heldWeb: HeldWeb? = null

    private val leave = Runnable { letGo() }
    /** The page is behind another one: a film may be opening there, whose sound is not to be touched. */
    private var away = false

    /**
     * Makes the trailer "Fragman" would open ready: [p]'s first one, or its coming [episode]'s. [web]: YouTube's page
     * too, when it is that one's turn. On the main thread; everything slow is off it.
     */
    fun ready(a: Activity, p: Pick, episode: EpisodeTrailers.Found? = null, web: Boolean = false) {
        val prefs = Prefs(a)
        if (Fx.lite || !prefs.trailerInApp) return
        main.removeCallbacks(leave)
        away = false
        val what = "${p.key}|${episode?.video.orEmpty()}|$web"
        val fresh = held?.let { System.currentTimeMillis() - it.at < GOOD_MS } == true || heldWeb != null
        if (what == wanted || (fresh && wanted.substringBeforeLast('|') == what.substringBeforeLast('|'))) return
        letGo()
        wanted = what
        val mine = ++turn
        val (height, hdr) = TrailerActivity.size(a).let { HeroWeb.carried(it.first) to it.second }
        val app = a.applicationContext
        sound(app)
        val page = java.lang.ref.WeakReference(a)
        worker.execute {
            try {
                if (episode == null) {
                    if (OwnTrailers.of(p) == null) StreailerTrailers.lookup(p)
                }
                fun find(k: String) = if (OwnTrailers.mine(k) || TrailerActivity.nativeOk(prefs)) YouTubeStreams.find(k, height, TrailerDecoders::canDecode, hdr) else null
                var best = episode?.play ?: TrailerActivity.bestTrailer(p)
                if (best.isEmpty()) return@execute
                var found = find(best)
                // LeXia's own has no address now: the one that plays in its place is made ready.
                if (found == null && episode == null && SharpTrailers.mine(best)) {
                    best = TrailerActivity.bestTrailer(p)
                    if (best.isEmpty() || SharpTrailers.mine(best)) return@execute
                    found = find(best)
                }
                val key = best
                val source = found
                if (source != null && episode == null && StreailerTrailers.unofficial(key, source.channel, p)) return@execute
                main.post {
                    val on = page.get()
                    if (mine != turn || away || on == null || on.isFinishing || on.isDestroyed) return@post
                    try {
                        if (source != null) held = hold(app, p, key, source, height, hdr)
                        else if (web && !OwnTrailers.mine(key) && !TrailerActivity.nativeOk(prefs)) heldWeb = holdWeb(app, key, p.trailers.firstOrNull { it.key == key }?.label.orEmpty(), height)
                    } catch (_: Throwable) {
                        letGo()
                    }
                }
                // Its Turkish lines with it: the first one is there when it is said.
                if (source != null && source.texts.isNotEmpty())
                    TrailerWords.get(key, TrailerFacts(source, p.trailers.firstOrNull { it.key == key }?.label.orEmpty()), source.userAgent) {}
            } catch (_: Throwable) {
            }
        }
    }

    /** [key] made ready at this size, to be played now; it is the caller's from here on. Null: there is none. */
    fun take(key: String, height: Int, hdr: Boolean): Held? {
        val h = held ?: return null
        if (h.key != key || h.height != height || h.hdr != hdr || h.exo.playerError != null || System.currentTimeMillis() - h.at > GOOD_MS) return null
        held = null
        wanted = ""
        h.open()
        return h
    }

    /**
     * YouTube's page made ready, with its key in it or not: it plays any. One still on its way does not hear "play", and
     * "Fragman" waited for nothing (30 Aralık): it goes, and the trailer's page loads its own.
     */
    fun takeWeb(): HeldWeb? {
        val h = heldWeb ?: return null
        if (!h.hears) {
            letGo()
            return null
        }
        heldWeb = null
        wanted = ""
        return h
    }

    /** The page is left: what it made ready goes, unless the trailer's page takes it in a moment. */
    fun leaving() {
        away = true
        main.removeCallbacks(leave)
        main.postDelayed(leave, 3_000)
    }

    fun letGo() {
        main.removeCallbacks(leave)
        turn++
        wanted = ""
        held?.exo?.release()
        held = null
        heldWeb?.view?.let { try { it.stopLoading(); it.destroy() } catch (_: Throwable) {} }
        heldWeb = null
    }

    internal fun heldKey(): String = held?.key ?: heldWeb?.key ?: ""

    // ---------- The player ----------

    /** The film's sound settings, for its trailer too ([LeXiaTrailerSound]). Read beside the rest: no trailer waits for it. */
    fun sound(ctx: Context) {
        val app = ctx.applicationContext
        Perf.later("trailerSound") {
            try {
                val prefs = Prefs(app)
                LeXiaTrailerSound.read(app, prefs.playSpeakerMode, prefs.playSoundCharacter, prefs.playHall)
            } catch (_: Exception) {
            }
        }
    }

    /** [p]'s trailer plays now: with its film's character, as loud as the others. */
    fun begin(p: Pick?, source: TrailerSource) = LeXiaTrailerSound.begin(character(p), source.lift)

    private fun character(p: Pick?) = p?.let { SoundCharacter.of(it.genres, it.isSeries) }.orEmpty()

    /** The trailer's sound goes through the same work as a film's. */
    private open class Sound(ctx: Context) : DefaultRenderersFactory(ctx) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context).setEnableFloatOutput(enableFloatOutput).setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(LeXiaTrailerSound.chain()).build()
    }

    /** LeXia's own player for a trailer's page. */
    fun player(ctx: Context, hold: Hold? = null): ExoPlayer = ExoPlayer.Builder(ctx, if (hold == null) Sound(ctx) else Late(ctx))
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        .setLoadControl(hold ?: TrailerBuffer.control())
        // A picture chip that hangs does not hold the remote: the page goes on without waiting for it.
        .setDetachSurfaceTimeoutMs(500)
        .build().also { p ->
            // Its Turkish lines are LeXia's own ([TrailerWords]), not a track of the video's.
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        }

    /** What the player is given for [key]. */
    fun media(key: String, source: TrailerSource, height: Int, hdr: Boolean): MediaSource {
        val item = MediaItem.Builder().setUri(source.video)
        if (source.hls) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        val sources = DefaultMediaSourceFactory(YouTubeChunkedDataSource.Factory(source.userAgent))
        val picture = if (OwnTrailers.mine(key)) OwnTrailers.media(source, height, hdr, quiet = LeXiaTrailerSound.here) else sources.createMediaSource(item.build())
        return if (source.audio != null) MergingMediaSource(picture, sources.createMediaSource(MediaItem.fromUri(source.audio))) else picture
    }

    private fun hold(app: Context, p: Pick, key: String, source: TrailerSource, height: Int, hdr: Boolean): Held {
        val hold = Hold()
        LeXiaTrailerSound.ready(character(p))
        val exo = player(app, hold)
        exo.volume = 0f
        exo.setMediaSource(media(key, source, height, hdr), TrailerTrim.start(source.channel, source.title))
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Nobody asked for it yet: found again when "Fragman" is pressed.
                if (held?.exo !== exo) return
                // Its list of sizes is broken: the title's next one is opened.
                if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED) OwnTrailers.failed(key)
                letGo()
            }
        })
        exo.prepare()
        return Held(key, height, hdr, source, exo, hold)
    }

    /** Fetches only the first seconds until the trailer is asked for ([TrailerBuffer] from then on). */
    class Hold : DefaultLoadControl(DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE), 15_000, 30_000, 2_000, 4_000, TrailerBuffer.BYTES, false, 0, false) {
        @Volatile var open = false
        override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean =
            (open || parameters.bufferedDurationUs < AHEAD_US) && super.shouldContinueLoading(parameters)
    }

    /**
     * The TV's picture chip is taken only once there is a place to draw in: it has one or two of them, and the page's
     * own silent trailer may be playing.
     */
    private class Late(ctx: Context) : Sound(ctx) {
        override fun buildVideoRenderers(
            context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
            eventHandler: Handler, eventListener: VideoRendererEventListener, allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>
        ) {
            out.add(object : MediaCodecVideoRenderer(
                Builder(context).setMediaCodecSelector(mediaCodecSelector).setCodecAdapterFactory(codecAdapterFactory)
                    .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs).setEnableDecoderFallback(enableDecoderFallback)
                    .setEventHandler(eventHandler).setEventListener(eventListener).setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY)
            ) {
                private var placed = false
                override fun handleMessage(messageType: Int, message: Any?) {
                    if (messageType == Renderer.MSG_SET_VIDEO_OUTPUT && message != null) placed = true
                    super.handleMessage(messageType, message)
                }
                override fun shouldInitCodec(codecInfo: MediaCodecInfo): Boolean = placed && super.shouldInitCodec(codecInfo)
            })
        }
    }

    // ---------- YouTube's page ----------

    private fun holdWeb(app: Context, key: String, label: String, height: Int): HeldWeb {
        val context = MutableContextWrapper(app)
        val w = WebView(context)
        w.setBackgroundColor(Color.BLACK)
        TrailerWebPage.dress(w)
        w.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                if (heldWeb?.view === view) letGo() else try { view.destroy() } catch (_: Throwable) {}
                return true
            }
        }
        val h = HeldWeb(key, w, TubeInside.into(w), context)
        w.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onReceivedTitle(view: WebView, title: String?) { if (title == "l") h.hears = true }
        }
        // Its Turkish lines too, as soon as YouTube tells what it carries: the first one is there when it is said.
        h.tube?.onTrailer = { of, facts -> if (of == key) TrailerWords.get(key, facts.copy(label = label), w.settings.userAgentString.orEmpty()) {} }
        TrailerWebPage.load(w, key, 0, dubbed = false, sharp = HeroWeb.asked(height), held = true)
        return h
    }
}
