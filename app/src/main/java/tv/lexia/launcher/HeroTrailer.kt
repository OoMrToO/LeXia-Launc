package tv.lexia.launcher

import android.app.Activity
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import java.util.concurrent.Executors

/**
 * The home screen's film picture turning into its trailer, without sound, after a few seconds
 * (Ayarlar › Görünüm › "Arkada fragman oynasın"). Uses the trailer page's own streams
 * (YouTubeStreams, YouTubeChunkedDataSource); nothing is shown until the first frame is drawn,
 * and any failure simply leaves the picture.
 */
@UnstableApi
internal class HeroTrailer(
    private val activity: Activity, private val stage: FrameLayout,
    /** YouTube's embedded player, when YouTube will not give LeXia the streams ([YouTubeStreams.blocked]); shared by the places of one page. */
    val web: HeroWeb = HeroWeb(activity, stage)
) {

    private val finder = Workers.single()
    private var player: ExoPlayer? = null
    private var view: TextureView? = null
    private var token = 0

    /** Playing (or about to): the hero keeps this film until it ends. */
    var active = false
        private set

    /** The embedded player gathers more of the trailer (it stuck): the page's own picture shows meanwhile. */
    var waiting = false
        private set

    /**
     * The picture's height: 720 is light for weaker TVs; the home screen asks 1080 (its trailer
     * takes the whole screen) until the TV is seen to drop frames, see [onStutter].
     */
    var height = 720

    /** Called once when this TV drops many frames playing the trailer, so the next ones go lighter. */
    var onStutter: (() -> Unit)? = null
    private var dropped = 0
    private var stutterSaid = false

    /** Called when the trailer ends or fails, so the hero can carry on. */
    var onFinished: (() -> Unit)? = null

    /**
     * The trailer's Turkish lines as they come (empty between them, and while they are not to be seen:
     * [TrailerPrompter]). A page that takes none costs nothing.
     */
    var onCues: ((List<androidx.media3.common.text.Cue>) -> Unit)? = null
    private val prompter = TrailerPrompter(activity) { onCues?.invoke(it) }

    /** What is known of the trailer playing: from YouTube, else only what the catalogue calls it. */
    private fun facts() = prompter.facts ?: TrailerFacts("", "", emptyList(), label(current))

    /** The trailer's picture has words written into it (subtitles): nothing over its foot, no moving closer. */
    val wordsInPicture: Boolean get() = facts().let { it.subtitled || it.foreignWords }

    /** How far over the screen's foot the lines stand at least, a part of its height ([TrailerPrompter.lift]). */
    val captionLift: Float get() = prompter.lift

    private fun label(id: String): String =
        film?.let { f -> f.trailers.firstOrNull { it.key == id }?.label ?: StreailerTrailers.cached(f)?.takeIf { it.key == id }?.label }.orEmpty()

    /** Called with true when the trailer's first frame shows, false when the picture comes back. */
    var onShowing: ((Boolean) -> Unit)? = null

    /**
     * True once the trailer stands whole over what is under it, false just before that is seen again. The still
     * picture went on moving closer behind the trailer, unseen: the TV drew the whole screen for each of its
     * frames, 60 a second, under a film of 24 (26 Aralık).
     */
    var onCovering: ((Boolean) -> Unit)? = null
    private var covering = false

    private fun cover(on: Boolean) {
        if (covering == on) return
        covering = on
        onCovering?.invoke(on)
    }

    /** [onShowing] was told true last. */
    private var showing = false

    /** The trailer is seen, or the picture under it again: said once each time, however the trailer went. */
    private fun show(on: Boolean) {
        if (!on) cover(false)
        if (showing == on) return
        showing = on
        onShowing?.invoke(on)
    }

    /** The sound comes up softly a few seconds after the picture (and goes softly when it stops). */
    var sound = false
        get() = field && !Unplugged.quiet
    private val unplugged = { setHeard(false) }

    /**
     * The sound track is loaded but stays silent until [setHeard] (the screensaver's "Ses tuşuyla":
     * the volume key brings the scene's sound in where it is).
     */
    var soundOnKey = false

    /** On the volume key: the scene's sound comes in softly (true) or goes (false). */
    fun setHeard(on: Boolean) {
        if (onWeb) {
            stage.removeCallbacks(soundUp)
            webHeard = on
            prompter.heard = on
            web.volume(if (on) SOUND_LEVEL else 0f, if (on) 1_200 else 500)
            return
        }
        val p = player ?: return
        if (!withSound) return
        prompter.heard = on
        stage.removeCallbacks(soundUp)
        volumeRise?.cancel()
        volumeRise = android.animation.ValueAnimator.ofFloat(p.volume, if (on) loud(shownSource) else 0f).apply {
            duration = if (on) 1_200 else 500
            addUpdateListener { player?.volume = it.animatedValue as Float }
            start()
        }
    }

    /** The trailer can be heard now. */
    val heard: Boolean get() = if (onWeb) webHeard else withSound && (player?.volume ?: 0f) > 0.02f

    /** A trailer is playing with its sound track ready ([setHeard] can bring it in). */
    val soundReady: Boolean get() = if (onWeb) withSound else withSound && player != null
    private var volumeRise: android.animation.ValueAnimator? = null
    private val soundUp = Runnable {
        if (onWeb) {
            webHeard = true
            web.volume(SOUND_LEVEL, 2_500)
            return@Runnable
        }
        val p = player ?: return@Runnable
        volumeRise?.cancel()
        volumeRise = android.animation.ValueAnimator.ofFloat(p.volume, loud(shownSource)).apply {
            duration = 2_500
            addUpdateListener { player?.volume = it.animatedValue as Float }
            start()
        }
    }

    /** The trailer playing now (its YouTube key) and how far in, in seconds; null when none is on screen. */
    fun where(): Pair<String, Int>? {
        if (onWeb) return if (current.isBlank() || !webShown) null else current to web.at
        val p = player ?: return null
        if (view == null || current.isBlank()) return null
        return current to (p.currentPosition / 1000L).toInt()
    }

    private var current = ""

    private var onWeb = false
    private var webHeard = false
    private var webShown = false

    /** It waited this long for the rest of it (no internet): the picture stays. */
    private val waitedOut = Runnable { if (waiting) finish(token) }

    /** YouTube's own captions, when LeXia's lines cannot be had ([HeroWeb.youTubesOwn]). */
    private fun webCaptions() = captionsOn(onCues != null, sound)

    /**
     * An original trailer nobody wrote down: the film's Turkish one to play instead (its key), or null
     * to keep it. Asked once per start, on the main thread (the screensaver).
     */
    var turkishInstead: ((String) -> String?)? = null

    /** Where to pick up a trailer that broke off mid-way, and how often it was picked up already. */
    private var resumeAt = 0L
    private var resumed = 0

    /** The film playing, and its trailers tried for this showing: a closed one gives way to its next. */
    private var film: Pick? = null
    private val tried = HashSet<String>()

    /** [film]: whose trailer it is; when YouTube will not play it, the film's next one is tried. */
    fun start(youtubeId: String, film: Pick? = null) {
        this.film = film
        tried.clear()
        begin(youtubeId)
        Unplugged.follow(unplugged)
    }

    /** What to play instead of [id], which will not play: the film's own trailer for the add-on's, else its next one. */
    private fun nextOne(id: String): String? =
        StreailerTrailers.failed(id)?.takeIf { it !in tried } ?: StreailerTrailers.spare(film, tried)

    private fun begin(youtubeId: String, at: Long = 0L) {
        stop()
        if (youtubeId.isBlank()) return
        resumeAt = at
        if (at == 0L) resumed = 0
        // After release (leaving the page) a late start does nothing instead of crashing.
        if (finder.isShutdown) return
        current = youtubeId
        tried.add(youtubeId)
        if (YouTubeStreams.blocked()) HeroWeb.warm(activity)
        val mine = ++token
        active = true
        finder.execute {
            val source = try {
                // [height]: 1080 full screen, 720 on a TV that stuttered at it.
                YouTubeStreams.find(youtubeId, height, TrailerDecoders::canDecode)
            } catch (_: Exception) {
                null
            }
            // Anyone's upload found by a YouTube search is not played: the film's own trailer, or
            // its official one, instead (looked up here, off the main thread).
            val rejected = source != null && StreailerTrailers.unofficial(youtubeId, source.channel)
            val official = if (rejected) try { StreailerTrailers.officialInstead(youtubeId) } catch (_: Exception) { null } else null
            activity.runOnUiThread {
                if (mine != token || activity.isFinishing) return@runOnUiThread
                val instead = source?.let { instead(youtubeId, TrailerFacts(it, label(youtubeId)).wordless) }
                if (instead != null) begin(instead)
                else if (rejected) official?.let { begin(it) } ?: finish(mine)
                else if (source != null) play(source, mine)
                // YouTube asks LeXia to prove it is not a bot (20 Aralık): its embedded player instead.
                else if (YouTubeStreams.blocked()) playWeb(youtubeId, mine)
                // It has no streams: the film's own one instead of the add-on's, else its next one.
                else nextOne(youtubeId)?.let { begin(it) } ?: finish(mine)
            }
        }
    }

    /** The film's Turkish trailer in place of [id], when this one starts and there is [nothing] to read ([turkishInstead]). */
    private fun instead(id: String, nothing: Boolean): String? =
        if (resumeAt == 0L && nothing) turkishInstead?.invoke(id)?.takeIf { it != id } else null

    /** The trailer in YouTube's embedded player: silent until shown, the same fade in and out. */
    private fun playWeb(id: String, mine: Int) {
        web.sitIn(stage)
        onWeb = true
        webHeard = false
        webShown = false
        withSound = sound || soundOnKey
        prompter.heard = sound && !soundOnKey
        web.onTrailer = told@{ of, told ->
            if (mine != token || of != id) return@told
            val facts = told.copy(label = label(id))
            val other = if (webShown) null else instead(id, facts.wordless)
            if (other != null) begin(other)
            else if (onCues != null) prompter.ask(id, facts, web.agent, null) { l ->
                if (l == null) web.youTubesOwn(id) else web.lines(id, l.lines)
            }
        }
        web.onLine = { of, line -> prompter.due(of, line) }
        web.onPlaying = playing@{ channel ->
            if (mine != token) return@playing
            // Anyone's upload found by a YouTube search: only from an official channel (17 Aralık).
            if (StreailerTrailers.unofficial(id, channel)) {
                web.stop()
                val mineNow = mine
                finder.execute {
                    val official = try { StreailerTrailers.officialInstead(id) } catch (_: Exception) { null }
                    activity.runOnUiThread { if (mineNow == token) official?.let { begin(it) } ?: finish(mineNow) }
                }
                return@playing
            }
            val v = web.view ?: return@playing
            if (!webShown) {
                webShown = true
                v.animate().alpha(1f).setDuration(1400).withEndAction { if (mine == token) cover(true) }.start()
                show(true)
                web.watchFrames()
                if (sound && withSound && !soundOnKey) stage.postDelayed(soundUp, SOUND_AFTER_MS)
            }
        }
        web.onWait = { on -> if (mine == token && webShown) wait(on) }
        web.onEnd = { if (mine == token) endSoftly(mine) }
        web.onError = {
            if (mine == token) {
                val alt = if (!webShown) nextOne(current) else null
                if (alt != null) begin(alt) else finish(mine)
            }
        }
        if (!web.play(id, (resumeAt / 1000L).toInt(), webCaptions())) {
            onWeb = false
            finish(mine)
            return
        }
        // Nothing showed in 20 seconds (embedding off, no connection): the picture stays.
        // One that gathers its first seconds is on its way: a while longer.
        fun nothing() = mine == token && onWeb && !webShown
        stage.postDelayed({
            if (nothing()) if (web.coming) stage.postDelayed({ if (nothing()) finish(mine) }, 10_000) else finish(mine)
        }, 20_000)
    }

    /**
     * The embedded trailer stuck (kullanıcı, 24 Aralık, TV fotoğrafı): YouTube's player goes from the
     * screen at once and the page's own picture shows, until it goes on just where it was.
     */
    private fun wait(on: Boolean) {
        if (on == waiting) return
        val v = web.view ?: return
        waiting = on
        stage.removeCallbacks(waitedOut)
        if (on) stage.postDelayed(waitedOut, WAIT_MS)
        v.animate().cancel()
        val mine = token
        v.animate().alpha(if (on) 0f else 1f).setDuration(if (on) 250L else 700L)
            .withEndAction { if (!on && mine == token) cover(true) }.start()
        show(!on)
    }

    private fun play(source: TrailerSource, mine: Int) {
        onWeb = false
        shownSource = source
        val texture = TextureView(activity).apply { alpha = 0f }
        stage.addView(texture, FrameLayout.LayoutParams(-1, -1))
        view = texture
        // A list of sizes (HLS) starts at the best one up to [height], not small and sharpening later:
        // the trailer takes the whole screen (TV, 9 Aralık: "koruma ekranında bulanık").
        val selector = androidx.media3.exoplayer.trackselection.DefaultTrackSelector(activity).apply {
            setParameters(buildUponParameters().setMaxVideoSize(height * 16 / 9, height).setForceHighestSupportedBitrate(true))
        }
        val exo = ExoPlayer.Builder(activity).setTrackSelector(selector).setLoadControl(TrailerBuffer.control()).build()
        player = exo
        exo.volume = 0f
        exo.setVideoTextureView(texture)
        // The safeguard: a TV that drops many frames at this size is told so (once) and goes lighter next time.
        dropped = 0
        exo.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onDroppedVideoFrames(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                dropped += droppedFrames
                if (height > 1080 && dropped >= STUTTER_FRAMES && !stutterSaid && mine == token) {
                    stutterSaid = true
                    onStutter?.invoke()
                }
            }
        })
        exo.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (mine == token) {
                    texture.animate().alpha(1f).setDuration(1400).withEndAction { if (mine == token) cover(true) }.start()
                    show(true)
                    if (sound && withSound && !soundOnKey) stage.postDelayed(soundUp, SOUND_AFTER_MS)
                    watchEnd(mine)
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                // Over: its last frame stands while it melts away.
                if (state == Player.STATE_ENDED && mine == token) if (texture.alpha > 0f) endSoftly(mine) else finish(mine)
            }

            override fun onPlayerError(error: PlaybackException) {
                if (mine != token) return
                // Broke off mid-way (the connection dropped): picked up where it was, twice at most,
                // instead of the next film coming before it ended (TV, 17 Aralık).
                if (texture.alpha > 0f && resumed < 2 && current.isNotBlank()) {
                    resumed++
                    val at = exo.currentPosition.coerceAtLeast(1L)
                    begin(current, at)
                    return
                }
                // Failed before showing anything: the film's own trailer for the add-on's, else its next one.
                val alt = if (texture.alpha == 0f) nextOne(current) else null
                if (alt != null) begin(alt) else finish(mine)
            }
        })
        // Its Turkish lines are LeXia's own ([TrailerWords]), not a track of the video's.
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, true).build()
        prompter.heard = sound && !soundOnKey
        if (onCues != null) prompter.ask(current, TrailerFacts(source, label(current)), source.userAgent, { exo.currentPosition }) { l ->
            // Written down, but nobody would translate it now; not on the screen yet: as with nothing to read.
            if (l == null && texture.alpha == 0f) instead(current, true)?.let { begin(it) }
        }
        val item = MediaItem.Builder().setUri(source.video)
        if (source.hls) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        val sources = DefaultMediaSourceFactory(YouTubeChunkedDataSource.Factory(source.userAgent))
        // Without sound only the picture is loaded; with it, YouTube's separate sound track too.
        val picture = sources.createMediaSource(item.build())
        // A single file and an HLS list carry their sound in the picture; else YouTube's separate track
        // (TV, 9 Aralık: single-file trailers stayed silent on the volume key).
        withSound = sound || soundOnKey
        exo.setMediaSource(
            if (withSound && source.audio != null) MergingMediaSource(picture, sources.createMediaSource(MediaItem.fromUri(source.audio)))
            else picture
        )
        // Past the channel's own logo (Box Office Türkiye).
        val from = maxOf(resumeAt, TrailerTrim.start(source.channel, source.title))
        if (from > 0L) exo.seekTo(from)
        exo.prepare()
        exo.playWhenReady = true
    }

    /**
     * The end, softly: on the trailer's last frame the picture comes forward a touch and melts into
     * the film's still, instead of cutting back to the picture at once (TV, 29 Kasım). Never before
     * it: "şu tarihte sinemalarda" stands in those last seconds (kullanıcı, 23 Aralık).
     */
    private fun watchEnd(mine: Int) {
        stage.postDelayed(object : Runnable {
            override fun run() {
                if (mine != token) return
                val p = player ?: return
                // The end card ("SUBSCRIBE", "abone ol") is not shown: the trailer ends where it starts.
                val end = shownSource?.let { TrailerTrim.end(it.channel, it.title, p.duration, it.endAt) }
                    ?: 0L
                val left = untilCut(p.currentPosition, p.duration, end)
                if (left == 0L) {
                    p.playWhenReady = false
                    endSoftly(mine)
                    return
                }
                stage.postDelayed(this, minOf(250L, left ?: 250L))
            }
        }, 1_000)
    }

    /** The trailer in LeXia's own player: its channel, title and end screen say where it ends ([TrailerTrim]). */
    private var shownSource: TrailerSource? = null

    private fun endSoftly(mine: Int) {
        if (onWeb) {
            val w = web.view ?: return finish(mine)
            show(false)
            if (webHeard) web.volume(0f, 500)
            w.animate().cancel()
            val base = maxOf(1f, web.shrink)
            w.animate().alpha(0f).scaleX(base * 1.04f).scaleY(base * 1.04f).setDuration(1_600)
                .withEndAction { w.scaleX = base; w.scaleY = base; if (mine == token) finish(mine) }.start()
            return
        }
        val v = view ?: return finish(mine)
        show(false)
        volumeRise?.cancel()
        player?.let { p ->
            if (p.volume > 0.02f) volumeRise = android.animation.ValueAnimator.ofFloat(p.volume, 0f).apply {
                duration = 1_400
                addUpdateListener { player?.volume = it.animatedValue as Float }
                start()
            }
        }
        v.animate().cancel()
        v.animate().alpha(0f).scaleX(1.04f).scaleY(1.04f).setDuration(1_600)
            .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
            .withEndAction { if (mine == token) finish(mine) }
            .start()
    }

    private fun finish(mine: Int) {
        if (mine != token) return
        stop()
        onFinished?.invoke()
    }

    /** The picture comes back (softly), the player is let go. */
    fun stop() {
        Unplugged.unfollow(unplugged)
        token++
        active = false
        // However it went: with its web engine lost nothing told the page, and the screensaver's words
        // and clock stayed away until another trailer came.
        show(false)
        stage.removeCallbacks(soundUp)
        volumeRise?.cancel()
        volumeRise = null
        val old = player
        player = null
        // Sound playing: it fades out first, then the player goes.
        if (old != null && old.volume > 0.02f) {
            android.animation.ValueAnimator.ofFloat(old.volume, 0f).apply {
                duration = 450
                addUpdateListener { old.volume = it.animatedValue as Float }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) = old.release()
                })
                start()
            }
        } else {
            old?.release()
        }
        prompter.stop()
        if (onWeb) {
            waiting = false
            stage.removeCallbacks(waitedOut)
            if (webHeard) web.volume(0f, 400)
            web.stop()
            onWeb = false
            webHeard = false
        }
        view?.let { v ->
            v.animate().cancel()
            v.animate().alpha(0f).setDuration(600).withEndAction { stage.removeView(v) }.start()
        }
        view = null
    }

    /** A trailer is about to be asked for: YouTube's page is made ready for it, when it is the one that will play. */
    fun prepare() {
        if (!active && !finder.isShutdown && YouTubeStreams.blocked()) web.prepare()
    }

    fun release() {
        // Leaving for good: no fade, the player goes at once.
        player?.volume = 0f
        stop()
        web.release()
        finder.shutdownNow()
    }

    private var withSound = false

    /**
     * The TV stuttered at this size: a size down for this run, 4K to 2K and 2K to 1080p; never
     * under 1080p.
     */
    fun stepDown() {
        // The next stutter at the new size is heard too.
        stutterSaid = false
        height = if (height > 1440) 1440 else 1080
    }

    companion object {
        /**
         * How sharp a trailer playing by itself is asked for (the home screen, the screensaver, Sinema
         * Gecesi): "Fragman kalitesi" ([Prefs.trailerRes]: 1080p, 2K by default, or 4K), on any
         * screen. YouTube has 2K and 4K in VP9/AV1: a TV without their decoder gets 1080p by itself.
         */
        /**
         * YouTube's own captions in the embedded player: only where the page shows lines ([wanted]), and
         * not on the home screen's trailer, whose sound comes by itself ([autoSound]): they would stand
         * under the page's own words. The page's script gives a dubbed trailer none.
         */
        internal fun captionsOn(wanted: Boolean, autoSound: Boolean) = wanted && !autoSound

        fun fullScreen(a: Activity): Int = Prefs(a).trailerRes.coerceIn(1080, 2160)

        private const val SOUND_AFTER_MS = 4_000L

        /** The longest wait for the rest of a trailer that stuck. */
        private const val WAIT_MS = 45_000L

        /**
         * How long until the trailer is cut at [end], all in ms: 0 now; null when it plays to its own
         * end (no card there, a very short video, or its length is not known yet).
         */
        internal fun untilCut(position: Long, duration: Long, end: Long): Long? =
            if (duration <= 10_000L || end <= 0L || end >= duration) null else maxOf(0L, end - position)
        private const val SOUND_LEVEL = 0.7f

        /** The sound behind a page: softer than on the trailer's own page, and as loud for every trailer. */
        internal fun loud(source: TrailerSource?): Float = SOUND_LEVEL * (source?.level ?: 1f)

        /** Dropped frames that mean this TV cannot keep up with the bigger picture. */
        private const val STUTTER_FRAMES = 40
    }
}
