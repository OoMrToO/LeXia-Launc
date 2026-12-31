// LeXia stand-in for a part of NuvioTV that the copied files refer to but LeXia does not
// have (Nuvio's navigation, Hilt). Not Nuvio code: keep it minimal.
package com.nuvio.tv

import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.focusable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transformations
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.coroutines.resume
import androidx.compose.animation.core.animateFloat
import com.nuvio.tv.data.repository.LeXiaLeft
import com.nuvio.tv.data.repository.LeXiaProgress
import com.nuvio.tv.ui.screens.player.PlayerScreen
import com.nuvio.tv.ui.screens.player.PlayerViewModel
import com.nuvio.tv.ui.screens.player.isUsingMpvEngine
import com.nuvio.tv.ui.screens.player.LeXiaSourceChip
import com.nuvio.tv.ui.screens.player.selectAudioTrack
import com.nuvio.tv.ui.screens.player.selectSubtitleTrack
import com.nuvio.tv.ui.screens.player.cinemaTitle
import com.nuvio.tv.ui.screens.player.LogoFit
import com.nuvio.tv.ui.screens.player.lexiaLogo
import com.nuvio.tv.ui.theme.NuvioTheme
import org.json.JSONObject
import java.net.URLEncoder

/**
 * NuvioTV's player screen (ui/screens/player/PlayerScreen.kt), unchanged, for one source that LeXia
 * picked: the extras are the route arguments of Nuvio's "player" route. Where Nuvio's navigation
 * would go on (back to its stream or detail screens, on to the next episode's sources), this
 * finishes and answers LeXia instead: [RESULT_FAILED], [RESULT_NEXT] (season and episode in the
 * data), RESULT_OK when watched to the end, RESULT_CANCELED otherwise.
 */
class LeXiaPlayerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android closed LeXia in the background and opens this page alone: the record of where the film stops
        // went with it, so the film would begin anew and nothing of it be kept. The source page goes on instead.
        if (savedInstanceState != null && progress == null) {
            finish()
            return
        }
        val extras = intent.extras
        val arguments: Map<String, String?> = extras?.keySet()?.associateWith { extras.getString(it) }.orEmpty()
        LeXiaNuvio.applyPlayerDefaults(this)
        // "Filme göre ses": this film's character, or as mixed (every start sets it, nothing carries over).
        LeXiaSoundNow.begin(this, intent.getStringExtra(EXTRA_SOUND))
        LeXiaSoundCharacter.stereoSource = false
        // What this TV plays, for the sound panel: read once, off the main thread.
        LeXiaSound.warm(this)
        // The last film's logo colour does not carry over.
        // Settings an old live TV session changed (removed, 9 Aralık) come back for films.
        runCatching { restoreFrameRate() }
        val keep = progress
        record = keep
        // An explanation kept from an earlier opening of this address is not this one's.
        LeXiaWithheld.forget(arguments["streamUrl"])
        val viewModel = ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                LeXiaNuvio.playerViewModel(applicationContext, arguments, keep) as T
        })[PlayerViewModel::class.java]
        playerViewModel = viewModel
        byHand = intent.getStringExtra(EXTRA_RESCUE) == RESCUE_MANUAL
        val curtain = LeXiaCinema.enabled && savedInstanceState == null
        com.nuvio.tv.ui.screens.player.LeXiaTech.shown = false
        setContent {
            // The player's windows in LeXia's colours (LeXiaTheme), Nuvio's code unchanged.
            LeXiaTheme.Wrap {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                PlayerScreen(
                    viewModel = viewModel,
                    onBackPress = { videoId, season, episode, _, completed ->
                        answer(if (completed) Activity.RESULT_OK else Activity.RESULT_CANCELED, videoId, season, episode)
                    },
                    onPlaybackErrorBack = { answer(RESULT_FAILED, null, null, null, reason = viewModel.uiState.value.error) },
                    onPlaybackEnded = { nextVideoId, nextSeason, nextEpisode, _ ->
                        if (nextVideoId != null && nextSeason != null && nextEpisode != null) {
                            answer(RESULT_NEXT, nextVideoId, nextSeason, nextEpisode)
                        } else {
                            answer(Activity.RESULT_OK, null, null, null)
                        }
                    }
                )
                if (curtain) Opening(viewModel)
                Credits(viewModel)
                com.nuvio.tv.ui.screens.player.LeXiaQualityCard(viewModel)
                com.nuvio.tv.ui.screens.player.LeXiaTechCard(viewModel)
                SoftSound(viewModel)
                StartClock(viewModel)
                StallWatch(viewModel)
                SoundSource(viewModel)
                KeptSound(viewModel)
                FourK(viewModel)
                FitScreen(viewModel)
                SubtitleKeeper(viewModel)
                MuteSubtitle(viewModel)
                if (quickFailMs > 0) QuickFail(viewModel, quickFailMs)
                Watchdog(viewModel)
                KeepPlace(viewModel)
                ReaderRescue(viewModel)
                StillFrame(viewModel)
                LeXiaRescueRunner(viewModel, this@LeXiaPlayerActivity, auto = intent.getStringExtra(EXTRA_RESCUE) != RESCUE_MANUAL)
                SoftSubtitles()
                NextSoon(viewModel)
                LearnIntro(viewModel)
                LearnEnd(viewModel)
                Notes(viewModel)
                Leaving()
                ErrorCard(viewModel)
                }
            }
        }
        // Nothing of the window's own behind the film, as in the original app.
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        // What the "Görüntü" fits do, for the player's words and [FitScreen].
        com.nuvio.tv.ui.screens.player.LeXiaPictureFit.attach(this)
        val title = arguments["contentId"].orEmpty()
        val app = applicationContext
        com.nuvio.tv.ui.screens.player.LeXiaPictureFit.onShape = { full -> Thread { LeXiaFitRate.learn(app, title, full) }.start() }
    }

    /**
     * The sound never bursts in: when the film starts, and when it plays again after a pause or a
     * stall, it rises from quiet to full in half a second. The player is made quiet beforehand,
     * while nothing plays: made quiet only once the sound was heard, every start was a moment at
     * full level cut down at once, a pop (TV, 22 Aralık).
     */
    @androidx.compose.runtime.Composable
    private fun SoftSound(viewModel: PlayerViewModel) {
        val state by viewModel.uiState.collectAsState()
        val playing = state.isPlaying && !state.showLoadingOverlay
        // The other player (mpv) has its own volume, which the player also sets for "Ses yükseltme":
        // that level is the top of the rise, and it is put back whatever happens (cila, 10 Aralık:
        // the soft start worked only in the film player).
        val mpvSound = mpvSound
        // The film player now; one built anew starts quiet too.
        var film by remember { mutableStateOf<androidx.media3.common.Player?>(null) }
        LaunchedEffect(Unit) {
            viewModel.uiState.collect {
                val now = viewModel.exoPlayer
                if (now !== film) {
                    film = now
                    if (now != null && !now.isPlaying) runCatching { now.volume = QUIET }
                }
            }
        }
        LaunchedEffect(playing, film, stood) {
            if (!playing) {
                // On its way out the sound is faded by [leaveSoftly], into a pause by [quietThen].
                if (!leaving && !softPause.busy) runCatching { film?.takeIf { !it.isPlaying }?.volume = QUIET }
                return@LaunchedEffect
            }
            val mpv = runCatching { if (viewModel.controller.isUsingMpvEngine()) viewModel.controller.mpvView else null }.getOrNull()
            if (mpv != null) {
                mpvSound.rise(mpv)
                return@LaunchedEffect
            }
            val exo = film ?: viewModel.exoPlayer ?: return@LaunchedEffect
            val steps = 20
            for (i in 0..steps) {
                // OK in the film's first moment: the sound is on its way down already, and stays with [quietThen].
                if (softPause.busy) return@LaunchedEffect
                runCatching { exo.volume = QUIET + (1f - QUIET) * i / steps }
                kotlinx.coroutines.delay(25)
            }
        }
        // Leaving in the middle of a rise: full again.
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                runCatching { viewModel.exoPlayer?.volume = 1f }
                runCatching { viewModel.controller.mpvView?.let { mpvSound.full(it) } }
            }
        }
    }

    /** The soft start on the other player: from 15 % of its own level up to it. */
    private class MpvSound {
        private var target: Double? = null
        private var lastSet: Double? = null

        suspend fun rise(v: com.nuvio.tv.ui.screens.player.NuvioMpvSurfaceView) {
            val now = runCatching { v.mpv.getPropertyDouble("volume") }.getOrNull() ?: return
            // A level LeXia did not set is the player's own (its first, or "Ses yükseltme" changed it).
            if (lastSet == null || kotlin.math.abs(now - (lastSet ?: now)) > 0.5) target = now
            val top = target ?: return
            try {
                for (i in 0..10) {
                    val level = top * (0.15 + 0.85 * i / 10)
                    runCatching { v.mpv.setPropertyDouble("volume", level) }
                    lastSet = level
                    kotlinx.coroutines.delay(50)
                }
            } finally {
                full(v)
            }
        }

        fun full(v: com.nuvio.tv.ui.screens.player.NuvioMpvSurfaceView) = share(v, 1f)

        /** [of] its own level (1: full). */
        fun share(v: com.nuvio.tv.ui.screens.player.NuvioMpvSurfaceView, of: Float) {
            val level = (target ?: return) * of
            runCatching { v.mpv.setPropertyDouble("volume", level) }
            lastSet = level
        }
    }

    private val mpvSound = MpvSound()

    /**
     * The last [NEXT_SOON_MS] of an episode: LeXia is told which comes next, so its sources are
     * looked for now and it starts at once. Once per next episode.
     */
    @androidx.compose.runtime.Composable
    private fun NextSoon(viewModel: PlayerViewModel) {
        val state by viewModel.uiState.collectAsState()
        // Of the time only what changes something here is asked, not every tick.
        val time = viewModel.playbackTimeline.collectAsState()
        val length by remember { derivedStateOf { if (time.value.isLive) 0L else time.value.duration.coerceAtLeast(0L) } }
        val ending by remember { derivedStateOf { length > 2 * NEXT_SOON_MS && length - time.value.currentPosition in 1..NEXT_SOON_MS } }
        val next = state.nextEpisode
        val near = next != null && next.hasAired && !next.isOtherType && ending
        var asked by remember { mutableStateOf("") }
        LaunchedEffect(length) { LeXiaCinema.episodeMs = length }
        LaunchedEffect(near, next?.videoId) {
            if (!near || next == null || asked == next.videoId) return@LaunchedEffect
            asked = next.videoId
            // The next episode is looked up now: the paused search goes on for it.
            LeXiaNuvio.pauseSearches(this@LeXiaPlayerActivity, false)
            try { LeXiaNuvio.nextEpisodeSoon?.invoke(next.season, next.episode) } catch (_: Exception) {}
        }
    }

    /**
     * "Öğrenen Girişi atla" ([LeXiaIntroMemory]): in a series without intro marks, the place skipped by
     * hand is kept, and the season's later episodes show the button there. Real marks always win.
     */
    @androidx.compose.runtime.Composable
    private fun LearnIntro(viewModel: PlayerViewModel) {
        val state by viewModel.uiState.collectAsState()
        val season = state.currentSeason
        val episode = state.currentEpisode
        LaunchedEffect(season, episode) {
            if (season == null || episode == null) return@LaunchedEffect
            kotlinx.coroutines.delay(2_000)
            val controller = viewModel.controller
            val id = controller.currentVideoId.orEmpty()
            if (!id.endsWith(":$season:$episode")) return@LaunchedEffect
            val key = id.removeSuffix(":$episode")
            val app = applicationContext
            val samples = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { LeXiaIntroMemory.samples(app, key) }
            val guess = LeXiaIntroMemory.guess(samples, episode)
            val learner = LeXiaIntroMemory.Learner()
            // "Girişi kendisi atlasın" ([LeXiaAutoSkip]): pressed in three episodes, passed over from then on.
            val series = id.removeSuffix(":$season:$episode")
            var skips = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { LeXiaAutoSkip.episodes(app, series) }
            LeXiaAutoSkip.take()
            val back = LeXiaAutoSkip.Back()
            var said = false
            var byHand = false
            val intro = com.nuvio.tv.data.local.AutoSkipSegmentType.INTRO
            while (true) {
                if (LeXiaAutoSkip.take()) {
                    // From the next episode on: in this one the viewer may still go back into it.
                    byHand = true
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { LeXiaAutoSkip.learn(app, series, "$season:$episode") }
                }
                // (The settings, read again, put their own back.)
                val auto = !byHand && skips.size >= LeXiaAutoSkip.ENOUGH
                if (auto && intro !in controller.autoSkipSegmentTypes) controller.autoSkipSegmentTypes = controller.autoSkipSegmentTypes + intro
                val passed = controller.skipIntervals.firstOrNull { LeXiaAutoSkip.isIntro(it.type) && "${it.provider}:${it.type}:${it.startTime}:${it.endTime}" in controller.autoSkippedIntervalKeys }
                if (auto && passed != null) {
                    if (!said) {
                        said = true
                        val first = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { LeXiaAutoSkip.firstTime(app, series) }
                        skippedNote.value = if (first) "Giriş atlandı  ·  Geri sararsan bir daha atlanmaz" else "Giriş atlandı"
                    }
                    if (back.feed(viewModel.playbackTimeline.value.currentPosition, (passed.startTime * 1000).toLong(), (passed.endTime * 1000).toLong())) {
                        skips = emptyList()
                        controller.autoSkipSegmentTypes = controller.autoSkipSegmentTypes - intro
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { LeXiaAutoSkip.forget(app, series) }
                        skippedNote.value = "Bu dizide giriş artık kendiliğinden atlanmaz"
                    }
                }
                // Intros skipped without asking: only a place two episodes agree on.
                val sure = samples.size > 1 || controller.autoSkipSegmentTypes.isEmpty()
                if (guess != null && sure && controller.skipIntroEnabled && controller.skipIntervals.none { it.type !in ENDINGS }) {
                    controller.skipIntervals = controller.skipIntervals + listOf(com.nuvio.tv.data.repository.SkipInterval(
                        guess.first / 1000.0, guess.second / 1000.0, "intro", LeXiaIntroMemory.PROVIDER))
                }
                val marked = controller.skipIntervals.any { it.provider != LeXiaIntroMemory.PROVIDER }
                val found = if (marked) null else learner.feed(viewModel.playbackTimeline.value.currentPosition, android.os.SystemClock.uptimeMillis())
                // The button itself, pressed a little late, teaches nothing new.
                if (found != null && (guess == null || kotlin.math.abs(found.second - guess.second) > 6_000L)) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        LeXiaIntroMemory.learn(app, key, LeXiaIntroMemory.Sample(episode, found.first, found.second))
                    }
                }
                kotlinx.coroutines.delay(500)
            }
        }
    }

    /**
     * "Öğrenen jenerik" ([LeXiaEndMemory]): in a series whose credits nobody marked, the place the viewer goes on to
     * the next episode by hand is kept, and once two episodes agree the card comes there. Real marks always win.
     */
    @androidx.compose.runtime.Composable
    private fun LearnEnd(viewModel: PlayerViewModel) {
        val state by viewModel.uiState.collectAsState()
        val season = state.currentSeason
        val episode = state.currentEpisode
        LaunchedEffect(season, episode) {
            if (season == null || episode == null) return@LaunchedEffect
            kotlinx.coroutines.delay(2_000)
            val c = viewModel.controller
            val id = c.currentVideoId.orEmpty()
            if (!id.endsWith(":$season:$episode")) return@LaunchedEffect
            val key = id.removeSuffix(":$episode")
            val app = applicationContext
            var guess = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { LeXiaEndMemory.guess(LeXiaEndMemory.samples(app, key)) }
            // Whether the card comes at [at] by itself, with these marks.
            fun comes(at: Long, length: Long, marks: List<com.nuvio.tv.data.repository.SkipInterval>) =
                com.nuvio.tv.ui.screens.player.PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
                    at, length, marks, c.nextEpisodeThresholdModeSetting, c.nextEpisodeThresholdPercentSetting, c.nextEpisodeThresholdMinutesBeforeEndSetting)
            fun real() = c.skipIntervals.filter { it.provider != LeXiaEndMemory.PROVIDER }
            launch {
                viewModel.uiState.map { (it.postPlayMode != null) to it.postPlayDismissedForCurrentEpisode }.distinctUntilChanged().collect { (card, closed) ->
                    val t = viewModel.playbackTimeline.value
                    if (real().any { it.type in ENDINGS }) return@collect
                    if (closed && guess != null && comes(t.currentPosition, t.duration, c.skipIntervals) && !comes(t.currentPosition, t.duration, real())) {
                        // The card was sent away where only LeXia had put it: it was too early.
                        guess = null
                        c.skipIntervals = c.skipIntervals.filterNot { it.provider == LeXiaEndMemory.PROVIDER && it.type in ENDINGS }
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { LeXiaEndMemory.forget(app, key) }
                    } else if (card && !comes(t.currentPosition + 1_500L, t.duration, c.skipIntervals)) {
                        val left = LeXiaEndMemory.credits(t.currentPosition, t.duration) ?: return@collect
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                            LeXiaEndMemory.learn(app, key, LeXiaEndMemory.Sample(episode, left))
                        }
                    }
                }
            }
            while (true) {
                val left = guess
                val length = viewModel.playbackTimeline.value.duration
                // Never where credits are skipped without asking: a guess is not sure enough for that.
                if (left != null && length > 2 * left && c.skipIntervals.none { it.type in ENDINGS } &&
                    com.nuvio.tv.data.local.AutoSkipSegmentType.OUTRO !in c.autoSkipSegmentTypes) {
                    c.skipIntervals = c.skipIntervals + com.nuvio.tv.data.repository.SkipInterval(
                        (length - left) / 1000.0, length / 1000.0, "outro", LeXiaEndMemory.PROVIDER)
                }
                kotlinx.coroutines.delay(1_000)
            }
        }
    }

    /** The viewer chose what plays (on the source page, or in here): LeXia does not close or replace it by itself. */
    private var byHand = false

    /**
     * Until the first picture: a source that would not open must not keep the film on "Yayın başlatılıyor". One LeXia
     * chose is left as soon as its error is known, else after [ms], and LeXia's source page takes over; one the viewer
     * chose stays with its error on the screen ([ErrorCard]). Another source chosen in here, or the other engine, has
     * the whole time again (28 Aralık); while the viewer looks through the list, or reads the error, it stands still.
     */
    @androidx.compose.runtime.Composable
    private fun QuickFail(viewModel: PlayerViewModel, ms: Long) {
        LaunchedEffect(Unit) {
            val clock = { System.nanoTime() / 1_000_000 }
            var until = clock() + ms
            var listAt = Long.MIN_VALUE / 2
            var brokenAt = -1L
            var url = ""
            val engines = HashSet<com.nuvio.tv.data.local.InternalPlayerEngine>()
            while (true) {
                val st = viewModel.uiState.value
                val now = clock()
                if (st.error == null && (st.isPlaying && !st.showLoadingOverlay || viewModel.controller.hasRenderedFirstFrame)) return@LaunchedEffect
                if (st.showSourcesPanel || st.showEpisodesPanel) { listAt = now; until = maxOf(until, now + AFTER_LIST_MS) }
                val address = st.currentStreamUrl.orEmpty()
                if (address.isNotEmpty() && address != url) {
                    // (A link the player renews by itself is no other source.)
                    if (url.isNotEmpty() && now - listAt < 60_000L) {
                        byHand = true
                        until = now + ms
                        engines.clear()
                    }
                    url = address
                }
                if (engines.add(st.internalPlayerEngine) && engines.size > 1) until = now + ms
                val error = st.error
                if (error == null) {
                    brokenAt = -1L
                    if (now > until) { answer(RESULT_FAILED, null, null, null, reason = REASON_TIMEOUT); return@LaunchedEffect }
                } else {
                    if (brokenAt < 0) brokenAt = now
                    until = now + ms
                    // (A moment for [ReaderRescue], which clears its own.)
                    if (!byHand && now - brokenAt > 500L) { answer(RESULT_FAILED, null, null, null, reason = error); return@LaunchedEffect }
                }
                kotlinx.coroutines.delay(100)
            }
        }
    }

    /** The picture's real height, read once it plays (0 until then), and of which source; sent back with the result. */
    private var realHeight = 0
    private var heightOf = ""
    /** The subtitle timing at the end (null when no subtitle was on, or it says nothing of the source on now). */
    private var lastSubtitleDelay: Int? = null

    /**
     * LeXia's watchdog, once the picture moves:
     * - the file's length against the film's (or episode's) known length ([EXTRA_EXPECT_MIN]): far
     *   shorter or longer in the first three minutes means another film or episode came, so LeXia's
     *   source list takes the next one ([REASON_WRONG]); what the viewer chose plays whatever its length;
     * - the picture's real height, so a site that labels 720p as 1080p is found out;
     * - the usual subtitle timing of the site it plays from, when this video has none of its own: another
     *   source has its own site's, not the one of the site before.
     */
    @androidx.compose.runtime.Composable
    private fun Watchdog(viewModel: PlayerViewModel) {
        val state by viewModel.uiState.collectAsState()
        val url = state.currentStreamUrl.orEmpty()
        // The source whose picture came last.
        var on by remember { mutableStateOf("") }
        if (url.isNotEmpty() && url != on && state.isPlaying && !state.showLoadingOverlay && state.error == null) on = url
        val subtitleOn = state.selectedSubtitleTrackIndex >= 0 || state.selectedAddonSubtitle != null
        val timing = remember { Timing() }
        if (on.isNotEmpty() && timing.url != on) {
            // Carried over from the source before: until it is changed it says nothing of this one's site.
            timing.carried = if (timing.url.isEmpty()) 0 else state.subtitleDelayMs
            timing.url = on
        }
        if (state.subtitleDelayMs != timing.carried) timing.carried = 0
        lastSubtitleDelay = if (subtitleOn && timing.carried == 0) state.subtitleDelayMs else null
        LaunchedEffect(on) {
            if (on.isEmpty()) return@LaunchedEffect
            // Another cut of the film (another length): the kept place moves by share, not by time.
            val (place, kept) = LeXiaResume.take()
            val first = viewModel.playbackTimeline.value
            LeXiaResume.moved(place, kept, first.duration, first.currentPosition)?.let {
                viewModel.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnSeekTo(it))
            }
            // Only of what the player was opened with is the length known, and only LeXia's own choice is taken back.
            val expect = if (byHand || changed(viewModel.uiState.value)) 0 else intent.getStringExtra(EXTRA_EXPECT_MIN)?.toIntOrNull() ?: 0
            if (heightOf != on) { heightOf = on; realHeight = 0 }
            repeat(10) {
                kotlinx.coroutines.delay(1500)
                if (viewModel.uiState.value.currentStreamUrl != on) return@LaunchedEffect
                if (realHeight <= 0) realHeight = viewModel.playerMediaInfo().videoHeight ?: 0
                val t = viewModel.playbackTimeline.value
                if (expect >= 20 && !byHand && t.duration > 0 && t.currentPosition < 3 * 60_000L) {
                    val minutes = t.duration / 60_000.0
                    if (minutes < expect * 0.5 || minutes > expect * 2.2) {
                        answer(RESULT_FAILED, null, null, null, reason = REASON_WRONG)
                        return@LaunchedEffect
                    }
                }
            }
        }
        LaunchedEffect(subtitleOn, on) {
            if (!subtitleOn || on.isEmpty() || timing.asked == on) return@LaunchedEffect
            // After the player's own setup (it restores this video's timing, if any).
            kotlinx.coroutines.delay(2500)
            if (viewModel.uiState.value.currentStreamUrl != on) return@LaunchedEffect
            timing.asked = on
            val own = record?.subtitleDelayMs(on)
                ?: if (changed(viewModel.uiState.value)) 0 else intent.getStringExtra(EXTRA_SITE_SUB_DELAY)?.toIntOrNull() ?: 0
            val now = viewModel.uiState.value.subtitleDelayMs
            // The viewer's own stays.
            if (now == timing.given && now != own) {
                viewModel.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnAdjustSubtitleDelay(own - now, showOverlay = false))
                timing.given = own
            }
        }
    }

    /** The subtitle's timing: [given] by LeXia (0: none), [carried] over from the source before the one at [url]. */
    private class Timing {
        var url = ""
        var asked = ""
        var given = 0
        var carried = 0
    }

    /** Not what the player was opened with any more: another source, or another episode. */
    private fun changed(st: com.nuvio.tv.ui.screens.player.PlayerUiState): Boolean {
        val opened = first ?: return false
        return st.currentStreamUrl != opened.first || "${st.currentSeason}:${st.currentEpisode}" != opened.second
    }

    /**
     * Another source chosen in the player ("Kaynak") goes on from where the film was. The player
     * does that itself only while the old source still plays; after it stalled or failed it
     * started over (TV, 30 Kasım: "kaynak değiştirince yine bölüm baştan başladı"). So LeXia
     * keeps the last place that really played, and once the new source plays near the start, it
     * goes there. Only for the same film or episode, once per switch.
     */
    @androidx.compose.runtime.Composable
    private fun KeepPlace(viewModel: PlayerViewModel) {
        val state by viewModel.uiState.collectAsState()
        val what = "${state.currentSeason}:${state.currentEpisode}"
        val url = state.currentStreamUrl.orEmpty()
        val playing = state.isPlaying && !state.showLoadingOverlay && !state.isBuffering
        val keep = remember { PlaceKeeper() }
        if (keep.of != what) {
            keep.of = what
            keep.place.forget()
            keep.target = 0L
        }
        if (url.isNotBlank() && url != keep.url) {
            // A switch (not the first source): where the old one really played last.
            if (keep.url.isNotBlank()) {
                keep.target = keep.place.at
                keep.switches++
            }
            keep.url = url
        }
        val playingNow by rememberUpdatedState(playing)
        LaunchedEffect(Unit) {
            viewModel.playbackTimeline.collect { t ->
                if (playingNow && keep.target == 0L) keep.place.played(t.currentPosition, android.os.SystemClock.uptimeMillis())
            }
        }
        LaunchedEffect(playing, keep.switches) {
            val target = keep.target
            if (!playing || target < 60_000L) return@LaunchedEffect
            kotlinx.coroutines.delay(800)
            val now = viewModel.playbackTimeline.value.currentPosition
            if (now < LeXiaPlace.START_MS && target - now > 30_000L) {
                viewModel.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnSeekTo(target))
            }
            keep.place.played(maxOf(target, now), android.os.SystemClock.uptimeMillis())
            keep.target = 0L
        }
    }

    /**
     * The player's file reader broke on a spot of the file ([LeXiaResume.readerFault]): its own
     * two retries go back to the same spot and break again, leaving "Oynatma Hatası" on screen.
     * Once per source, LeXia hands the file to the other engine at the same minute instead; when
     * that one starts near the beginning, it goes to the place that last played.
     */
    @androidx.compose.runtime.Composable
    private fun ReaderRescue(viewModel: PlayerViewModel) {
        val state by viewModel.uiState.collectAsState()
        val rescue = remember { Rescue() }
        val playing = state.isPlaying && !state.showLoadingOverlay && !state.isBuffering
        val playingNow by rememberUpdatedState(playing)
        val url = state.currentStreamUrl.orEmpty()
        val what = "${state.currentSeason}:${state.currentEpisode}"
        if (what != rescue.what) { rescue.what = what; rescue.place = 0L }
        if (url.isNotEmpty() && url != rescue.url) { rescue.url = url; rescue.done = false; rescue.target = 0L }
        LaunchedEffect(Unit) {
            viewModel.playbackTimeline.collect { t -> if (playingNow && rescue.target == 0L && t.currentPosition > 0L) rescue.place = t.currentPosition }
        }
        val fault = state.error?.takeIf { LeXiaResume.readerFault(it) }
        // (Each source's fault is its own, whatever its words; and the engine named may still be the one before's.)
        LaunchedEffect(fault, url, state.internalPlayerEngine) {
            if (fault == null || rescue.done) return@LaunchedEffect
            if (state.internalPlayerEngine == com.nuvio.tv.data.local.InternalPlayerEngine.MVP_PLAYER) return@LaunchedEffect
            rescue.done = true
            rescue.target = rescue.place
            viewModel.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnSwitchToMpvPlayer)
        }
        LaunchedEffect(playing, rescue.done) {
            val target = rescue.target
            if (!playing || target < 60_000L) return@LaunchedEffect
            kotlinx.coroutines.delay(800)
            val now = viewModel.playbackTimeline.value.currentPosition
            if (now < 20_000L) viewModel.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnSeekTo(target))
            rescue.target = 0L
        }
    }

    private class Rescue {
        var url = ""
        var what = ""
        var done = false
        var place = 0L
        var target = 0L
    }

    private class PlaceKeeper {
        var of = ""
        var url = ""
        val place = LeXiaPlace()
        var target = 0L
        var switches = 0
    }

    /** When the player opened, and how long until the picture first moved (-1 until then). */
    private val openedAt = android.os.SystemClock.elapsedRealtime()
    private var startMs = -1L

    /** Notes how many milliseconds the source took to show its first moving picture. */
    @androidx.compose.runtime.Composable
    private fun StartClock(viewModel: PlayerViewModel) {
        val state by viewModel.uiState.collectAsState()
        val plays = state.isPlaying && !state.showLoadingOverlay
        LaunchedEffect(plays, state.currentStreamUrl) { if (plays) LeXiaWithheld.forget(state.currentStreamUrl) }
        if (startMs < 0 && state.isPlaying && !state.showLoadingOverlay) {
            // (Of the source it was opened with; another one chosen meanwhile began later.)
            startMs = if (changed(state)) 0L else android.os.SystemClock.elapsedRealtime() - openedAt
        }
    }

    /**
     * Altyazı koruyucu (TV, 10 Aralık): (1) the subtitle chosen in the panel stays: when the player's
     * own automatic choice changes it (an add-on's subtitles came in later), it is put back, a few
     * times at most. (2) A Türkçe dublaj with scenes in another language: when the sound is Türkçe
     * and no subtitle is on, the film's own Türkçe subtitle meant for those scenes ("Forced",
     * "Zorunlu", "Yabancı", "Foreign", "Signs" in its name, or so marked) is put on by itself.
     */
    @androidx.compose.runtime.Composable
    private fun SubtitleKeeper(viewModel: PlayerViewModel) {
        LaunchedEffect(Unit) {
            com.nuvio.tv.ui.screens.player.LeXiaPanels.subtitlePin = null
            var putBack = 0
            var lastPutBack = 0L
            var forcedDone = false
            var of = ""
            var url = ""
            viewModel.uiState.collect { st ->
                // Another episode, or another file (a source switch): the film's own subtitles are
                // numbered anew there, so a pinned number would put on whatever is in that place
                // (another language). An add-on's subtitle of the same episode, and "Kapalı", carry over.
                val what = "${st.currentSeason}:${st.currentEpisode}"
                val file = st.currentStreamUrl.orEmpty()
                val held = com.nuvio.tv.ui.screens.player.LeXiaPanels.subtitlePin
                if (of.isNotEmpty() && what != of) {
                    // "Kapalı" holds on; a subtitle of the last episode does not.
                    if (held?.key != "off") com.nuvio.tv.ui.screens.player.LeXiaPanels.subtitlePin = null
                    forcedDone = false
                    putBack = 0
                } else if (url.isNotEmpty() && file.isNotEmpty() && file != url && held != null && held.key.startsWith("t:")) {
                    com.nuvio.tv.ui.screens.player.LeXiaPanels.subtitlePin = null
                    putBack = 0
                }
                of = what
                if (file.isNotEmpty()) url = file
                // The TV is silent and its subtitle is on: what was chosen comes back with the sound.
                if (LeXiaMuteSubtitle.on) return@collect
                val now = com.nuvio.tv.ui.screens.player.lexiaSubtitleNow(st)
                val pin = com.nuvio.tv.ui.screens.player.LeXiaPanels.subtitlePin
                val clock = android.os.SystemClock.elapsedRealtime()
                if (pin != null) {
                    if (now != pin.key && putBack < 3 && clock - lastPutBack > 1500L) {
                        putBack++
                        lastPutBack = clock
                        unseen(viewModel, pin.pick)
                    }
                    return@collect
                }
                if (forcedDone || now != "off" || !st.subtitleStyle.useForcedSubtitles) return@collect
                val audio = st.audioTracks.getOrNull(st.selectedAudioTrackIndex) ?: return@collect
                if (!com.nuvio.tv.ui.screens.player.isTurkish(audio.language)) return@collect
                val forced = st.subtitleTracks.firstOrNull { t ->
                    com.nuvio.tv.ui.screens.player.isTurkish(t.language) && (t.isForced || FORCED_NAME.containsMatchIn(t.name))
                } ?: return@collect
                forcedDone = true
                // Not as the viewer's own choice: that opened the subtitle window over the film as it
                // began and kept it there until Geri (25 Aralık), and was kept for the next time.
                viewModel.controller.autoSubtitleSelected = true
                viewModel.controller.selectSubtitleTrack(forced.index)
            }
        }
    }

    /** The TV's sound off: Türkçe subtitle; on again: as it was ([LeXiaMuteSubtitle]). */
    @androidx.compose.runtime.Composable
    private fun MuteSubtitle(viewModel: PlayerViewModel) {
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        androidx.compose.runtime.DisposableEffect(viewModel) {
            val silence = LeXiaSilence(this@LeXiaPlayerActivity, scope)
            val subtitle = LeXiaMuteSubtitle(viewModel.controller, FORCED_NAME)
            this@LeXiaPlayerActivity.silence = silence
            silence.watch()
            val job = scope.launch {
                kotlinx.coroutines.flow.combine(silence.now, viewModel.uiState) { off, st -> off to st }.collect { (off, st) -> subtitle.follow(off, st) }
            }
            onDispose {
                job.cancel()
                silence.unwatch()
                subtitle.forget()
                if (this@LeXiaPlayerActivity.silence === silence) this@LeXiaPlayerActivity.silence = null
            }
        }
    }
    private var silence: LeXiaSilence? = null

    /** A choice made again by LeXia itself: the player opens its subtitle window and its controls with every choice, here the screen stays as it was. */
    private fun unseen(viewModel: PlayerViewModel, pick: () -> Unit) {
        val was = viewModel.uiState.value
        pick()
        viewModel.controller._uiState.update {
            it.copy(showSubtitleOverlay = was.showSubtitleOverlay, showControls = was.showControls, showPauseOverlay = was.showPauseOverlay)
        }
    }

    /**
     * What the player says for a moment on plates of its own: the new source ("Source: …"), the screen's refresh rate,
     * its engines' names. The first is said in LeXia's words on LeXia's glass, the others not at all ("Teknik bilgi"
     * has them for who asks).
     */
    @androidx.compose.runtime.Composable
    private fun Notes(viewModel: PlayerViewModel) {
        var said by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(Unit) {
            viewModel.uiState.collect { st ->
                if (!st.showStreamSourceIndicator && !st.showDisplayModeInfo && !st.showPlayerEngineSwitchInfo) return@collect
                // (LeXia's own switch says it itself, at the bottom.)
                if (st.showStreamSourceIndicator && !LeXiaRescue.switching) said = com.nuvio.tv.ui.screens.player.lexiaSource(st.streamSourceIndicatorText.substringAfter(": "))
                viewModel.controller._uiState.update {
                    it.copy(showStreamSourceIndicator = false, showDisplayModeInfo = false, showPlayerEngineSwitchInfo = false)
                }
            }
        }
        LaunchedEffect(said) {
            if (said == null) return@LaunchedEffect
            kotlinx.coroutines.delay(2_600)
            said = null
        }
        LeXiaSourceChip(said)
        val skipped by skippedNote.collectAsState()
        LaunchedEffect(skipped) {
            if (skipped == null) return@LaunchedEffect
            kotlinx.coroutines.delay(3_200)
            skippedNote.value = null
        }
        LeXiaSourceChip(skipped.takeIf { said == null }, skipped = true)
    }

    /** What [LearnIntro] has to say of a beginning passed over. */
    private val skippedNote = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /**
     * Tells the sound work whether the sound chosen now is stereo in the file ([LeXiaSoundCharacter.stereoSource]).
     * And, once per file, before it is heard: the film's own sound instead of a narrator's or its makers' talk
     * ([com.nuvio.tv.ui.screens.player.LeXiaMainSound]), unless that is what the viewer chose for this film.
     */
    @androidx.compose.runtime.Composable
    private fun SoundSource(viewModel: PlayerViewModel) {
        androidx.compose.runtime.DisposableEffect(viewModel) {
            val panels = com.nuvio.tv.ui.screens.player.LeXiaPanels
            val open = { v: com.nuvio.tv.domain.model.Video -> answer(RESULT_NEXT, v.id, v.season, v.episode) }
            panels.player = viewModel.controller
            panels.episode = open
            val leave = { answer(RESULT_LEAVE, null, null, null) }
            panels.leave = leave
            onDispose {
                if (panels.player === viewModel.controller) panels.player = null
                if (panels.episode === open) panels.episode = null
                if (panels.leave === leave) panels.leave = null
            }
        }
        LaunchedEffect(Unit) {
            var looked = ""
            viewModel.uiState.collect { st ->
                LeXiaSoundCharacter.stereoSource = st.audioTracks.getOrNull(st.selectedAudioTrackIndex)?.channelCount in 1..2
                LeXiaSoundCharacter.louderDb = st.audioAmplificationDb
                val file = st.currentStreamUrl.orEmpty()
                if (file == looked || st.selectedAudioTrackIndex !in st.audioTracks.indices || st.serverAudioTracks.isNotEmpty()) return@collect
                looked = file
                val c = viewModel.controller
                val asked = (c.rememberedTrackPreference ?: c.loadedTrackPreference ?: c.persistedTrackPreference)?.audio?.name
                val own = com.nuvio.tv.ui.screens.player.LeXiaMainSound.instead(st.audioTracks, st.selectedAudioTrackIndex, asked)
                // Not as the viewer's own choice (that one is kept for the next time).
                if (own >= 0) c.selectAudioTrack(own)
            }
        }
        LaunchedEffect(Unit) {
            // The player starts every film with its voice channel as mixed and forgets the setting: it is given
            // once, as soon as the player has set its own ([LeXiaSoundPath.centreDb] says why).
            while (!viewModel.controller.hasInitializedCenterMixForSession) kotlinx.coroutines.delay(20)
            val db = LeXiaSoundPath.centreDb
            if (db > 0 && viewModel.uiState.value.centerMixLevelDb == 0) {
                viewModel.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnSetCenterMixLevelDb(db))
            }
        }
    }

    /**
     * "Ses gecikmesi" and "Sesi yükselt" as the viewer left them in this film or series (26 Aralık: both were
     * forgotten with the film). The delay belongs to the site too: another one's copy has its lips elsewhere, so
     * it is asked for again with every source chosen in here.
     */
    @androidx.compose.runtime.Composable
    private fun KeptSound(viewModel: PlayerViewModel) {
        LaunchedEffect(Unit) {
            val c = viewModel.controller
            while (!c.hasInitializedAudioAmplificationForSession) kotlinx.coroutines.delay(20)
            // Kept for every film ("Sonraki filmlerde de yükselt"), that one is it.
            val db = if (viewModel.uiState.value.persistAudioAmplification) 0 else record?.louderDb() ?: 0
            if (db > 0) LeXiaSoundNow.startLouder(c, db)
        }
        LaunchedEffect(Unit) {
            var of = ""
            viewModel.uiState.collect { st ->
                val url = st.currentStreamUrl.orEmpty()
                if (url.isEmpty() || url == of) return@collect
                of = url
                record?.soundDelayMs(url)?.let { LeXiaSoundNow.startDelay(viewModel.controller, it) }
            }
        }
        androidx.compose.runtime.DisposableEffect(Unit) {
            val keep = { url: String, delayMs: Int?, louderDb: Int? -> record?.keepSound(url, delayMs, louderDb); Unit }
            LeXiaSoundNow.keep = keep
            onDispose { if (LeXiaSoundNow.keep === keep) LeXiaSoundNow.keep = null }
        }
    }

    private val wifi by lazy { LeXiaFourK.Wifi(this) }
    @Volatile private var fourK = false

    /**
     * What only a 4K film gets ([LeXiaFourK]): told by the picture itself, not by the source's label.
     * By then the player has fitted the refresh rate. Another source in the player is looked at again.
     */
    @androidx.compose.runtime.Composable
    private fun FourK(viewModel: PlayerViewModel) {
        val state by viewModel.uiState.collectAsState()
        LaunchedEffect(state.currentStreamUrl) {
            var turns = 0
            while (turns++ < 1200) {
                val f = runCatching { viewModel.exoPlayer?.videoFormat }.getOrNull()
                if (f != null && f.width > 0 && f.height > 0) {
                    fourK = LeXiaFourK.isFourK(f.width, f.height)
                    // Only while the player is the page in front ([onPause] lets go).
                    wifi.hold(fourK && LeXiaCinema.playing)
                    if (!fourK) return@LaunchedEffect
                    // Zoomed from its start it stays at the TV's usual mode ([LeXiaFitRate]): the 4K one comes with "Sığdır".
                    val title = intent.getStringExtra("contentId").orEmpty()
                    val mode = viewModel.uiState.value.aspectMode
                    if (kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { LeXiaFitRate.zooms(applicationContext, title, mode) }) {
                        val plain = com.nuvio.tv.ui.screens.player.AspectMode.ORIGINAL
                        do {
                            viewModel.uiState.first { it.aspectMode == plain }
                            kotlinx.coroutines.delay(com.nuvio.tv.ui.screens.player.LeXiaFitScreen.BACK_AFTER_MS)
                        } while (viewModel.uiState.value.aspectMode != plain)
                    }
                    // The film waits while the screen changes: starting in the middle of it, the
                    // picture froze and the sound broke up (TV, 22 Aralık).
                    val hold = LeXiaHold { LeXiaCinema.playing && !viewModel.controller.userPausedManually }
                    try {
                        LeXiaFourK.screen(this@LeXiaPlayerActivity, { hold.follow(viewModel.exoPlayer) }, { hold.letGo() })
                    } finally {
                        hold.letGo()
                    }
                    return@LaunchedEffect
                }
                kotlinx.coroutines.delay(50)
            }
        }
    }

    /** The screen's refresh rate while a fit zooms the film ([com.nuvio.tv.ui.screens.player.LeXiaFitScreen]). */
    @androidx.compose.runtime.Composable
    private fun FitScreen(viewModel: PlayerViewModel) {
        val screen = remember { com.nuvio.tv.ui.screens.player.LeXiaFitScreen(this) }
        LaunchedEffect(Unit) {
            // The film waits while the screen changes, as in [FourK].
            val hold = LeXiaHold { LeXiaCinema.playing && !viewModel.controller.userPausedManually }
            screen.follow(com.nuvio.tv.ui.screens.player.LeXiaPictureFit.zoomed, { hold.follow(viewModel.exoPlayer) }, { hold.letGo() })
        }
    }

    /** Takılma hafızası: how steadily the source this player was opened with plays. */
    private val stalls = LeXiaStalls()

    // ---------- "Devam et": what it was left on ----------

    /** LeXia's record of this film, handed over as the player opened. */
    private var record: LeXiaProgress? = null
    /** What the player was opened with, once it names it: the address and the episode. */
    private var first: Pair<String, String>? = null
    /** The last source whose picture came (the viewer or LeXia may change it in here), for [tellLeft]. */
    private var on: LeXiaLeft? = null
    private var answered = false
    private var told = false

    private fun noteSource(viewModel: PlayerViewModel, st: com.nuvio.tv.ui.screens.player.PlayerUiState) {
        val url = st.currentStreamUrl?.takeIf { it.isNotBlank() } ?: return
        val what = "${st.currentSeason}:${st.currentEpisode}"
        val opened = first ?: (url to what).also { first = it }
        // With an error the state may still say "playing", of the source before.
        if (!st.isPlaying || st.isBuffering || st.showLoadingOverlay || st.error != null || on?.url == url) return
        on = LeXiaLeft(
            url, st.currentStreamName.orEmpty(), st.currentStreamAddonName.orEmpty(), viewModel.controller.getCurrentHeaders(),
            changed = url != opened.first,
            elsewhere = if (what == opened.second) null else intent.getStringExtra("contentId").orEmpty() + ":" + what,
            playedMs = 0, stalls = 0, stallMs = 0, silent = false, description = st.currentStreamDescription.orEmpty()
        ).also { record?.plays(it) }
    }

    /** Left by any way out. A source that would not go on ([RESULT_FAILED]) is nothing to go on from. */
    private fun tellLeft() {
        val now = on ?: return
        val silent = isFinishing && !answered
        if (told) return
        told = isFinishing
        stalls.close()
        record?.left(LeXiaLeft(now.url, now.name, now.addonName, now.headers, now.changed, now.elsewhere, stalls.playedMs, stalls.stalls, stalls.stallMs, silent, now.description))
    }

    @androidx.compose.runtime.Composable
    private fun StallWatch(viewModel: PlayerViewModel) {
        LaunchedEffect(Unit) {
            viewModel.uiState.collect { st ->
                val seeking = st.showSeekOverlay || st.pendingSeekPosition != null || st.pendingPreviewSeekPosition != null
                // The viewer's own pause: what loads meanwhile is not the source's stop.
                val paused = st.showPauseOverlay || runCatching { viewModel.controller.userPausedManually }.getOrDefault(false)
                stalls.on(st.currentStreamUrl, st.isPlaying, st.isBuffering, seeking, paused)
                noteSource(viewModel, st)
            }
        }
        LaunchedEffect(Unit) {
            // The film plays: the source search left behind waits ([LeXiaNuvio.pauseSearches]).
            viewModel.uiState.first { it.isPlaying }
            LeXiaNuvio.pauseSearches(this@LeXiaPlayerActivity, true)
        }
        LaunchedEffect(Unit) {
            // A jump in the position (a seek, "Devam et", the next part of a film) is not a stall.
            var lastPos = -1L
            var lastAt = 0L
            viewModel.playbackTimeline.collect { t ->
                val now = android.os.SystemClock.elapsedRealtime()
                // Forward further than the clock, or back: a jump. Standing still (paused, loading) is not.
                val moved = t.currentPosition - lastPos
                if (lastPos >= 0 && (moved > (now - lastAt) + SEEK_JUMP_MS || moved < -SEEK_JUMP_MS)) stalls.seeked()
                lastPos = t.currentPosition
                lastAt = now
            }
        }
    }

    /*
     * Canlı TV (removed, 9 Aralık) changed film settings while it played and kept what they were
     * in "lexia_live": they are put back here, once, on a TV that still has them.
     */
    private fun restoreLooks() {
        val keep = applicationContext.getSharedPreferences("lexia_live", MODE_PRIVATE)
        keep.getString("soundWas", null)?.let { was ->
            LeXiaNuvio.setSoundPath(applicationContext, was)
            keep.edit().remove("soundWas").commit()
        }
        keep.getString("aspectWas", null)?.let { was ->
            if (was.isNotBlank()) LeXiaNuvio.setAspectMode(this, was)
            keep.edit().remove("aspectWas").commit()
        }
        restoreNight(keep)
    }

    private fun restoreNight(keep: android.content.SharedPreferences) {
        val was = keep.getString("nightWas", null) ?: return
        LeXiaNuvio.setNightMode(this, was)
        keep.edit().remove("nightWas").commit()
    }

    private fun restoreFrameRate() {
        val keep = applicationContext.getSharedPreferences("lexia_live", MODE_PRIVATE)
        if (keep.getBoolean("afrWasOn", false)) {
            runCatching { LeXiaNuvio.setFrameRateMatching(this, true) }
            keep.edit().remove("afrWasOn").apply()
        }
        runCatching { restoreBuffer() }
        runCatching { restoreLooks() }
    }

    private fun restoreBuffer() {
        val keep = applicationContext.getSharedPreferences("lexia_live", MODE_PRIVATE)
        val was = keep.getString("bufWas", null) ?: return
        val p = was.split('|')
        if (p.size == 3) LeXiaNuvio.setStartBuffer(this, p[0].toBoolean(), p[1].toIntOrNull() ?: 5_000, p[2].toIntOrNull() ?: 3_000)
        keep.edit().remove("bufWas").apply()
    }

    private var playerViewModel: PlayerViewModel? = null

    /** The film moves or is on its way: LeXia's screensaver stays away (asked by the launcher). */
    val pictureMoves: Boolean get() {
        val vm = playerViewModel ?: return true
        return LeXiaRest.moves(vm.uiState.value, runCatching { vm.controller.userPausedManually }.getOrDefault(false))
    }

    /** How long LeXia's own pause screen keeps the screen before the screensaver; 0 when it is not up. */
    val pauseScreenMs: Long get() =
        if (playerViewModel?.uiState?.value?.showPauseOverlay == true) com.nuvio.tv.ui.screens.player.PAUSE_SCREEN_MS else 0L

    private val quickFailMs: Long get() = intent.getStringExtra(EXTRA_QUICK_FAIL)?.toLongOrNull() ?: 0L

    /** While "Bunu sevdiysen" is up: its hold on the remote ([SuggestionPanel]). */
    private var panelKeys: ((android.view.KeyEvent) -> Boolean)? = null

    /** A Geri that a list of LeXia's own took is still held down. */
    private var ownBack = false

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        lastKeyAt = android.os.SystemClock.uptimeMillis()
        silence?.key(event)
        if (panelKeys?.invoke(event) == true) return true
        // Geri on the "Jenerik" card closes the card, not the film.
        if (event.keyCode == android.view.KeyEvent.KEYCODE_BACK && !passingBack &&
            com.nuvio.tv.ui.screens.player.LeXiaCreditsBack.take(event)) return true
        // Sinematik çıkış: Geri that will close the film is held back for a moment while the sound
        // goes down and the picture goes dark, then given to the player as it was pressed.
        if (event.keyCode == android.view.KeyEvent.KEYCODE_BACK && !passingBack) {
            if (leaving) return true
            val pressed = event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0
            val list = com.nuvio.tv.ui.screens.player.LeXiaRemote.back
            // Taken by a list of LeXia's own, or the same press coming up after the list it closed has gone.
            val mine = if (pressed) list != null else ownBack
            ownBack = mine && event.action != android.view.KeyEvent.ACTION_UP
            if (mine) {
                if (pressed) list?.invoke()
                return true
            }
            // Over the film alone Geri first takes the information card away.
            if (pressed && com.nuvio.tv.ui.screens.player.LeXiaTech.shown && willLeave()) {
                com.nuvio.tv.ui.screens.player.LeXiaTech.shown = false
                ownBack = true
                return true
            }
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0 && willLeave()) {
                leaveSoftly(event)
                return true
            }
        }
        return ownKey(event) || pausesSoftly(event) || give(event)
    }

    /** "Ses ve Altyazı" over the film, on the list of [side] (null: as it opens by itself); nothing for a film with neither. */
    private fun openSound(vm: PlayerViewModel, st: com.nuvio.tv.ui.screens.player.PlayerUiState, side: com.nuvio.tv.ui.screens.player.LeXiaPanels.Side?) {
        if (st.audioTracks.isEmpty() && st.subtitleTracks.isEmpty() && st.addonSubtitles.isEmpty()) return
        com.nuvio.tv.ui.screens.player.LeXiaPanels.side = side
        if (st.showPauseOverlay) vm.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnDismissPauseOverlay)
        vm.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnShowAudioOverlay)
    }

    /** ◀ or ▶ went to the next episode's card: its release goes there too. */
    private var cardKey = false

    /**
     * The keys of a remote that mean something else, or nothing, to the player's own page. The subtitle key and the
     * sound key open LeXia's one panel and close it, Menü the options; ■ never starts a film that stands; ▶▶| goes to
     * the next episode when this one has no scenes to go through.
     */
    private fun ownKey(event: android.view.KeyEvent): Boolean {
        val vm = playerViewModel ?: return false
        val st = vm.uiState.value
        val pressed = event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0
        if (event.keyCode == android.view.KeyEvent.KEYCODE_INFO) {
            // (The provider's own page of information is never opened.)
            val card = com.nuvio.tv.ui.screens.player.LeXiaTech
            if (pressed && (card.shown || filmAlone(st) && !st.showLoadingOverlay)) card.shown = !card.shown
            return true
        }
        if (st.error != null || st.playbackEnded || st.showLoadingOverlay) return false
        if (event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
            // The release belongs to whoever had the press.
            if (event.action == android.view.KeyEvent.ACTION_DOWN)
                cardKey = !st.showControls && com.nuvio.tv.ui.screens.player.LeXiaRemote.card?.invoke(event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) == true
            return cardKey.also { if (event.action == android.view.KeyEvent.ACTION_UP) cardKey = false }
        }
        when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_CAPTIONS, android.view.KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> {
                if (st.showSubtitleDelayOverlay || st.showSubtitleTimingDialog) return false
                if (pressed) when {
                    st.showAudioOverlay || st.showSubtitleOverlay -> vm.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnDismissTransientOverlay)
                    filmAlone(st) -> openSound(vm, st, null)
                }
                return true
            }
            // The coloured keys (27 Aralık): red the subtitles, green the sound, yellow the sources; the same key again closes them.
            android.view.KeyEvent.KEYCODE_PROG_RED, android.view.KeyEvent.KEYCODE_PROG_GREEN -> {
                val panels = com.nuvio.tv.ui.screens.player.LeXiaPanels
                val sound = com.nuvio.tv.ui.screens.player.LeXiaPanels.Side.SOUND
                val side = if (event.keyCode == android.view.KeyEvent.KEYCODE_PROG_GREEN) sound else com.nuvio.tv.ui.screens.player.LeXiaPanels.Side.SUBTITLES
                if (pressed) when {
                    st.showAudioOverlay && (panels.side ?: sound) != side -> panels.side = side
                    st.showAudioOverlay -> vm.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnDismissTransientOverlay)
                    filmAlone(st) -> openSound(vm, st, side)
                }
                return true
            }
            android.view.KeyEvent.KEYCODE_PROG_YELLOW -> {
                if (pressed) when {
                    st.showSourcesPanel -> vm.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnDismissSourcesPanel)
                    filmAlone(st) -> {
                        if (st.showPauseOverlay) vm.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnDismissPauseOverlay)
                        vm.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnShowSourcesPanel)
                    }
                }
                return true
            }
            android.view.KeyEvent.KEYCODE_MENU -> {
                if (!filmAlone(st)) return false
                if (pressed) when {
                    com.nuvio.tv.ui.screens.player.LeXiaRemote.optionsOpen -> vm.hideControls()
                    else -> {
                        com.nuvio.tv.ui.screens.player.LeXiaRemote.options = true
                        if (st.showPauseOverlay) vm.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnDismissPauseOverlay)
                        else if (!st.showControls) vm.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnToggleControls)
                    }
                }
                return true
            }
            android.view.KeyEvent.KEYCODE_MEDIA_STOP ->
                return !st.isPlaying && runCatching { vm.controller.userPausedManually }.getOrDefault(false)
            android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> {
                if (st.chapters.isNotEmpty() || st.nextEpisode?.hasAired != true || !filmAlone(st)) return false
                if (pressed) vm.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnPlayNextEpisode)
                return true
            }
        }
        return false
    }

    /**
     * The screen's own handling of [event]. An OK nothing on it took means what OK means over a film: stop, or go
     * on. The remote is nowhere for a quarter of a second while the controls come up ("Oynat" is given it only
     * then), and OK pressed in that moment was lost: pause and at once play did nothing (25 Aralık).
     */
    private fun give(event: android.view.KeyEvent): Boolean {
        if (super.dispatchKeyEvent(event)) return true
        if (event.action != android.view.KeyEvent.ACTION_DOWN || event.repeatCount > 0 ||
            event.keyCode !in com.nuvio.tv.ui.screens.player.OK_KEYS) return false
        val vm = playerViewModel ?: return false
        val st = vm.uiState.value
        if (leaving || st.showLoadingOverlay || !filmAlone(st) || !okIsFree(st)) return false
        quietThen { vm.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnPlayPause) }
        return true
    }

    /** No button of its own over the film for OK ("Girişi atla", the "Jenerik" card). */
    private fun okIsFree(st: com.nuvio.tv.ui.screens.player.PlayerUiState): Boolean =
        !com.nuvio.tv.ui.screens.player.LeXiaRemote.skipShown && com.nuvio.tv.ui.screens.player.LeXiaCreditsBack.handler == null

    // ---------- Yumuşak duraklatma (24 Aralık) ----------

    private val softPause by lazy {
        val main = android.os.Handler(mainLooper)
        LeXiaSoftPause { ms, run -> main.postDelayed(run, ms) }
    }
    /** The key held back while the sound goes down (0: none), and that it came up meanwhile. */
    private var heldKey = 0
    private var heldUp: android.view.KeyEvent? = null

    /** A key that will stop the film waits the moment its sound takes to go down, then does what it does. */
    private fun pausesSoftly(event: android.view.KeyEvent): Boolean {
        if (heldKey != 0 && event.keyCode == heldKey) {
            if (event.action == android.view.KeyEvent.ACTION_UP) heldUp = android.view.KeyEvent(event)
            return true
        }
        if (event.action != android.view.KeyEvent.ACTION_DOWN || event.repeatCount > 0 || heldKey != 0 || !willPause(event.keyCode)) return false
        val down = android.view.KeyEvent(event)
        heldKey = event.keyCode
        heldUp = null
        quietThen {
            val up = heldUp
            heldKey = 0
            heldUp = null
            give(down)
            if (up != null) give(up)
        }
        return true
    }

    /** [keyCode] now would stop the film: it plays, and nothing over it takes the key. */
    private fun willPause(keyCode: Int): Boolean {
        val st = playerViewModel?.uiState?.value ?: return false
        if (!st.isPlaying || st.showLoadingOverlay || st.showPauseOverlay || !filmAlone(st)) return false
        return when (keyCode) {
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, android.view.KeyEvent.KEYCODE_MEDIA_STOP -> true
            // With the controls or a button up OK is theirs.
            in com.nuvio.tv.ui.screens.player.OK_KEYS -> !st.showControls && okIsFree(st)
            else -> false
        }
    }

    /** The playing film's sound goes down softly, then [stop]; at once when there is nothing to hear. */
    internal fun quietThen(stop: () -> Unit) {
        val vm = playerViewModel
        val mpv = runCatching { vm?.controller?.takeIf { it.isUsingMpvEngine() }?.mpvView }.getOrNull()
        val exo = if (mpv == null) vm?.exoPlayer else null
        val playing = { vm?.uiState?.value?.isPlaying == true }
        val from = if (mpv != null) 1f else runCatching { exo?.volume }.getOrNull()
        if (!playing() || from == null || leaving || softPause.busy) return stop()
        softPause.then(from, { v -> if (mpv != null) mpvSound.share(mpv, v) else runCatching { exo?.volume = v } }, { playing() && !leaving }) {
            if (!isFinishing && !isDestroyed && !leaving) {
                stop()
                if (!playing()) stood++
            } else heldKey = 0
        }
    }

    /**
     * How often [quietThen] stopped the film: the soft start comes after each, also when it plays again before
     * the screen has seen it stand (OK twice within a frame or two left it silent).
     */
    private var stood by mutableStateOf(0)

    private var leaving by mutableStateOf(false)
    private var passingBack = false

    /** Geri now would close the player: nothing open over the film, no "Girişi atla" (the player's own order of Geri). */
    private fun willLeave(): Boolean {
        val st = playerViewModel?.uiState?.value ?: return false
        return !st.showControls && !st.showPauseOverlay && filmAlone(st) && !com.nuvio.tv.ui.screens.player.LeXiaRemote.skipShown
    }

    /** No panel, card or error over the film (its controls and its pause screen aside). */
    private fun filmAlone(st: com.nuvio.tv.ui.screens.player.PlayerUiState): Boolean =
        st.error == null && !st.playbackEnded &&
            st.postPlayMode == null && !st.showAudioOverlay && !st.showSubtitleOverlay &&
            !st.showStreamInfoOverlay && !st.showMoreDialog && !st.showSubtitleTimingDialog &&
            !st.showSubtitleDelayOverlay && !st.showSubtitleStylePanel && !st.showPartyPanel &&
            !st.showSourcesPanel && !st.showChaptersPanel && !st.showEpisodesPanel && !st.showSpeedDialog

    private fun leaveSoftly(down: android.view.KeyEvent) {
        val vm = playerViewModel ?: return
        leaving = true
        val mpv = runCatching { if (vm.controller.isUsingMpvEngine()) vm.controller.mpvView else null }.getOrNull()
        val exo = if (mpv == null) vm.exoPlayer else null
        val exoFrom = runCatching { exo?.volume }.getOrNull() ?: 1f
        val mpvFrom = runCatching { mpv?.mpv?.getPropertyDouble("volume") }.getOrNull()
        val main = android.os.Handler(mainLooper)
        val steps = 6
        for (i in 1..steps) main.postDelayed({
            val k = 1f - i / steps.toFloat()
            runCatching { exo?.volume = exoFrom * k }
            if (mpvFrom != null) runCatching { mpv?.mpv?.setPropertyDouble("volume", mpvFrom * k) }
        }, i * 50L)
        main.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            passingBack = true
            try {
                super.dispatchKeyEvent(android.view.KeyEvent(down.downTime, down.eventTime, android.view.KeyEvent.ACTION_DOWN, down.keyCode, 0))
                super.dispatchKeyEvent(android.view.KeyEvent(down.downTime, android.os.SystemClock.uptimeMillis(), android.view.KeyEvent.ACTION_UP, down.keyCode, 0))
            } finally {
                passingBack = false
            }
            // Something the player closes first (a skip button) took the Geri: the film comes back.
            main.postDelayed({
                if (isFinishing || isDestroyed) return@postDelayed
                leaving = false
                runCatching { exo?.volume = exoFrom }
                if (mpvFrom != null) runCatching { mpv?.mpv?.setPropertyDouble("volume", mpvFrom) }
            }, 400)
        }, steps * 50L + 40L)
    }

    /**
     * The film would not open (LeXia's rescue could not help): LeXia's glass over the player's own
     * error screen. ◀ ▶ choose, OK does it, Geri is "Başka kaynak" (as the player's own Geri was).
     */
    @Composable
    private fun ErrorCard(viewModel: PlayerViewModel) {
        val state by viewModel.uiState.collectAsState()
        val error = state.error
        var shown by remember { mutableStateOf(false) }
        // A moment's grace: a reader fault or a quick rescue clears it before it is seen.
        LaunchedEffect(error) {
            shown = false
            if (error == null) return@LaunchedEffect
            kotlinx.coroutines.delay(600)
            shown = true
        }
        if (error == null) return
        if (!shown) {
            // Until then the dark, not the provider's own page of the fault; and no key goes to that page.
            androidx.compose.runtime.DisposableEffect(Unit) {
                val held: (android.view.KeyEvent) -> Boolean = { it.keyCode != android.view.KeyEvent.KEYCODE_BACK }
                panelKeys = held
                onDispose { if (panelKeys === held) panelKeys = null }
            }
            Box(Modifier.fillMaxSize().background(Color.Black))
            return
        }
        val mpv = state.showSwitchToMpvErrorAction &&
            state.internalPlayerEngine != com.nuvio.tv.data.local.InternalPlayerEngine.MVP_PLAYER
        val labels = if (mpv) listOf("Başka kaynak", "Diğer oynatıcıyla dene", "Geri dön") else listOf("Başka kaynak", "Geri dön")
        var chosen by remember(labels.size) { mutableIntStateOf(0) }
        fun act(i: Int) {
            when (labels.getOrNull(i)) {
                "Başka kaynak" -> answer(RESULT_FAILED, null, null, null, reason = error)
                "Diğer oynatıcıyla dene" -> viewModel.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnSwitchToMpvPlayer)
                "Geri dön" -> answer(Activity.RESULT_CANCELED, null, null, null)
            }
        }
        androidx.compose.runtime.DisposableEffect(labels.size) {
            panelKeys = { e ->
                val down = e.action == android.view.KeyEvent.ACTION_DOWN
                when (e.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) chosen = (chosen - 1).coerceAtLeast(0); true }
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) chosen = (chosen + 1).coerceAtMost(labels.size - 1); true }
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        if (down && e.repeatCount == 0) act(chosen); true
                    }
                    android.view.KeyEvent.KEYCODE_BACK -> { if (e.action == android.view.KeyEvent.ACTION_UP) act(0); true }
                    android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> true
                    else -> false
                }
            }
            onDispose { panelKeys = null }
        }
        val backdrop = intent.getStringExtra("backdrop")?.let { java.net.URLDecoder.decode(it, "UTF-8") }
        // The line went, not the source: said so, and it waits ([LeXiaLineBack]). What LeXia does about it stood under this card.
        val waiting = LeXiaLineBack.waiting.value
        val doing = LeXiaRescueNote.said.value.takeIf { LeXiaRescue.switching }
        when {
            waiting != LeXiaLineBack.Wait.NO -> com.nuvio.tv.ui.screens.player.LeXiaErrorCard(
                "", backdrop, chosen, labels,
                if (waiting == LeXiaLineBack.Wait.LINE) "İnternet bağlantısı yok" else "Bağlantı bekleniyor",
                if (waiting == LeXiaLineBack.Wait.LINE) "Bağlantı gelince film kaldığı yerden kendiliğinden sürecek."
                else "Kaynak şu an yanıt vermiyor. Yanıt verince film kaldığı yerden kendiliğinden sürecek."
            )
            doing != null -> com.nuvio.tv.ui.screens.player.LeXiaErrorCard("", backdrop, chosen, labels, "Yayın kesildi", doing)
            else -> com.nuvio.tv.ui.screens.player.LeXiaErrorCard(LeXiaWithheld.explains(state.currentStreamUrl, error)?.text ?: error, backdrop, chosen, labels)
        }
    }

    /** The dark the film leaves into, its logo (or name) in the middle for a moment. */
    @Composable
    private fun Leaving() {
        val a = remember { Animatable(0f) }
        LaunchedEffect(leaving) {
            if (leaving) a.animateTo(1f, tween(300, easing = FastOutSlowInEasing)) else a.snapTo(0f)
        }
        val gone by remember { derivedStateOf { a.value <= 0f } }
        if (gone) return
        val logo = intent.getStringExtra("logo")?.let { java.net.URLDecoder.decode(it, "UTF-8") }
        val title = intent.getStringExtra("title")?.let { java.net.URLDecoder.decode(it, "UTF-8") }.orEmpty()
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = a.value }.background(Color.Black), contentAlignment = Alignment.Center) {
            if (!logo.isNullOrBlank()) {
                val context = LocalContext.current
                AsyncImage(
                    model = remember(logo) { lexiaLogo(context, logo, soft = false) },
                    contentDescription = title, contentScale = LogoFit,
                    modifier = Modifier.height(90.dp).widthIn(max = 420.dp), alpha = 0.85f
                )
            } else if (title.isNotBlank()) {
                Text(title, style = cinemaTitle(40f).copy(color = Color.White.copy(alpha = 0.85f), textAlign = TextAlign.Center),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 48.dp))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        LeXiaCinema.playing = true
        if (fourK) wifi.hold(true)
    }

    override fun onPause() {
        super.onPause()
        LeXiaSoundNow.keepNow()
        tellLeft()
        LeXiaCinema.playing = false
        if (fourK) wifi.hold(false)
    }

    override fun onDestroy() {
        // The search goes on behind the source page again.
        if (isFinishing) LeXiaNuvio.pauseSearches(this, false)
        // Asleep when the Home key closed it: there was no pause to tell it in.
        if (isFinishing) tellLeft()
        super.onDestroy()
    }

    /**
     * Sinema modu, the opening: no curtains. The film's picture rests in the middle with the sides
     * dark, its logo (or name) in the centre, dim at first, filling from the bottom up like an
     * hourglass as the source loads (how far ahead it has buffered; a slow creep while nothing has
     * come yet). When the picture moves, the logo fills to the top and everything fades into the film.
     */
    @Composable
    private fun Opening(viewModel: PlayerViewModel) {
        val state by viewModel.uiState.collectAsState()
        var started by remember { mutableStateOf(false) }
        if (!started && state.isPlaying && !state.showLoadingOverlay) started = true
        // The sand: what is loaded, and before the first bytes come a slow creep with the time. Read only where it is
        // drawn: the page was built anew ten times a second while the TV was busy opening the film (25 Aralık).
        val fill = remember { Animatable(0f) }
        LaunchedEffect(started) {
            if (started) { fill.animateTo(1f, tween(450, easing = FastOutSlowInEasing)); return@LaunchedEffect }
            val began = android.os.SystemClock.uptimeMillis()
            while (true) {
                val t = viewModel.playbackTimeline.value
                val ahead = (t.bufferedPosition - t.currentPosition).coerceAtLeast(0L)
                val fromBuffer = (ahead / START_BUFFER_MS.toFloat()).coerceIn(0f, 1f) * 0.95f
                val fromTime = 0.3f * (1f - kotlin.math.exp(-(android.os.SystemClock.uptimeMillis() - began + 400) / 7000f))
                val to = maxOf(fromBuffer, fromTime)
                if (to > fill.value) fill.animateTo(to, tween(400, easing = androidx.compose.animation.core.LinearEasing)) else kotlinx.coroutines.delay(200)
            }
        }
        val shown = remember { Animatable(1f) }
        // The film is playing: the curtain goes at once (TV, 29 Kasım: the sound came 1,5 s before
        // the picture, and the controls a key brought up stayed hidden behind it).
        LaunchedEffect(started) {
            if (started) shown.animateTo(0f, tween(400, easing = FastOutSlowInEasing))
        }
        LaunchedEffect(started, state.showControls, state.showPauseOverlay) {
            if (started && (state.showControls || state.showPauseOverlay)) shown.snapTo(0f)
        }
        // The source would not open, or a panel was opened before the picture: the curtain goes, so
        // the error and its buttons (or the panel) are seen instead of a logo stuck at 95 %.
        val under = state.error != null || state.showSourcesPanel || state.showEpisodesPanel || state.showAudioOverlay ||
            state.showSubtitleOverlay || state.showMoreDialog || state.showSpeedDialog
        LaunchedEffect(under) { if (under) shown.snapTo(0f) }
        val gone by remember { derivedStateOf { shown.value <= 0f } }
        if ((started || under) && gone) return

        fun extra(name: String) = intent.getStringExtra(name)?.let { java.net.URLDecoder.decode(it, "UTF-8") }
        val logo = extra("logo")
        val backdrop = extra("backdrop")
        val title = extra("title").orEmpty()
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = shown.value }
                .background(Color.Black)
        ) {
            if (!backdrop.isNullOrBlank()) {
                // Soft and dim, as on Apple TV: the film's mood behind the logo, not a picture to read
                // (cila, 10 Aralık, kullanıcı seçti). Asked small and blurred small: no work for a weak TV
                // while the film is starting.
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current).data(backdrop).size(480, 270)
                        .transformations(com.nuvio.tv.ui.util.BlurTransformation(10)).crossfade(true).build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    alpha = 0.55f
                )
            }
            // The sides and corners dark, the middle open.
            val radius = with(androidx.compose.ui.platform.LocalDensity.current) { maxWidth.toPx() * 0.62f }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            0f to Color.Transparent,
                            0.55f to Color.Black.copy(alpha = 0.55f),
                            1f to Color.Black,
                            radius = radius
                        )
                    )
            )
            androidx.compose.foundation.layout.Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(contentAlignment = Alignment.Center) {
                var logoFailed by remember { mutableStateOf(logo.isNullOrBlank()) }
                if (!logoFailed) {
                    val context = LocalContext.current
                    val request = remember(logo) { lexiaLogo(context, logo, soft = false) }
                    val size = Modifier.height(LeXiaLogo.OPENING_TALL.dp).widthIn(max = LeXiaLogo.OPENING_WIDE.dp)
                    // Dim: the empty glass.
                    AsyncImage(
                        model = request, contentDescription = title, contentScale = LogoFit,
                        modifier = size, alpha = 0.22f, onError = { logoFailed = true }
                    )
                    // Bright: the sand, rising from the bottom.
                    AsyncImage(
                        model = request, contentDescription = null, contentScale = LogoFit,
                        modifier = size.risingFill(fill)
                    )
                } else {
                    val style = cinemaTitle(46f).copy(textAlign = TextAlign.Center)
                    val mod = Modifier.padding(horizontal = 48.dp).widthIn(max = 900.dp)
                    Text(title, style = style.copy(color = Color.White.copy(alpha = 0.22f)), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = mod)
                    Text(title, style = style.copy(color = Color.White), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = mod.risingFill(fill))
                }
            }
            // A series says which episode is coming (as Apple TV+ does): "2. Sezon · 5. Bölüm · Name".
            val season = state.currentSeason
            val episode = state.currentEpisode
            if (season != null && episode != null) {
                Text(
                    "$season. Sezon  ·  $episode. Bölüm" +
                        (LeXiaEpisodeWords.name(season, episode, state.currentEpisodeTitle)?.let { "  ·  $it" } ?: ""),
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.4.sp, color = Color.White.copy(alpha = 0.78f), textAlign = TextAlign.Center),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 22.dp, start = 48.dp, end = 48.dp).widthIn(max = 900.dp)
                )
            }
            // What is opening, as LeXia's icon badges (17 Aralık): "4K UHD · DOLBY VISION · ATMOS 5.1".
            val badges = remember { intent.getStringExtra(EXTRA_BADGES)?.split('|')?.filter { it.isNotBlank() }.orEmpty() }
            if (badges.isNotEmpty()) {
                androidx.compose.foundation.layout.Row(
                    Modifier.padding(top = 26.dp).alpha(0.9f),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    badges.forEach { com.nuvio.tv.ui.screens.player.LeXiaQualityBadge(it) }
                }
            }
            }
        }
    }

    /**
     * Son kare (cila, 10 Aralık, kullanıcı seçti): while the film plays, a small copy of the picture
     * is taken every few seconds (192×108, GPU-scaled: nothing a weak TV feels). When the source is
     * changed, or the film stalls for more than a moment, the screen does not go black: that last
     * picture stays, softly blurred and dimmed, with the film's logo breathing in the middle, and the
     * film comes back out of it. A picture that cannot be copied (protected video) leaves it out.
     */
    @Composable
    private fun StillFrame(viewModel: PlayerViewModel) {
        val state by viewModel.uiState.collectAsState()
        val playing = state.isPlaying && !state.showLoadingOverlay && !state.isBuffering
        var still by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
        var everPlayed by remember { mutableStateOf(false) }
        if (playing) everPlayed = true
        LaunchedEffect(playing) {
            if (!playing) return@LaunchedEffect
            kotlinx.coroutines.delay(1_500)
            while (true) {
                copyPicture()?.let { b ->
                    // Off the main thread: worked out there every four seconds, all through the film.
                    val soft = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        try { com.nuvio.tv.ui.util.BlurTransformation(6).transform(b, coil3.size.Size.ORIGINAL) } catch (_: Exception) { b }
                    }
                    still = soft.asImageBitmapSafe()
                }
                kotlinx.coroutines.delay(4_000)
            }
        }
        // Waiting: a new source loading, or a stall longer than a moment (a short one is not covered).
        val waiting = everPlayed && state.error == null && (state.showLoadingOverlay || state.isBuffering)
        var show by remember { mutableStateOf(false) }
        LaunchedEffect(waiting) {
            if (!waiting) { show = false; return@LaunchedEffect }
            kotlinx.coroutines.delay(if (state.showLoadingOverlay) 0L else 1_200L)
            show = true
        }
        val panel = state.showSourcesPanel || state.showEpisodesPanel || state.showAudioOverlay ||
            state.showSubtitleOverlay || state.showMoreDialog || state.showSpeedDialog || state.showPauseOverlay || state.showControls
        val picture = still
        val shown = androidx.compose.animation.core.animateFloatAsState(
            if (show && !panel && picture != null) 1f else 0f, tween(if (show) 250 else 450, easing = FastOutSlowInEasing), label = "still"
        )
        val gone by remember { derivedStateOf { shown.value <= 0f } }
        if (gone || picture == null) return
        val breath = androidx.compose.animation.core.rememberInfiniteTransition(label = "breath").animateFloat(
            0.45f, 0.9f,
            androidx.compose.animation.core.infiniteRepeatable(tween(1_100, easing = FastOutSlowInEasing), androidx.compose.animation.core.RepeatMode.Reverse),
            label = "breath"
        )
        fun extra(name: String) = intent.getStringExtra(name)?.let { java.net.URLDecoder.decode(it, "UTF-8") }
        val logo = extra("logo")
        val title = extra("title").orEmpty()
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.background(Color.Black)) {
            androidx.compose.foundation.Image(
                picture, contentDescription = null, contentScale = ContentScale.Crop,
                filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                modifier = Modifier.fillMaxSize()
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
            Box(Modifier.align(Alignment.Center).graphicsLayer { alpha = breath.value }, contentAlignment = Alignment.Center) {
                var logoFailed by remember(logo) { mutableStateOf(logo.isNullOrBlank()) }
                if (!logoFailed) {
                    val context = LocalContext.current
                    AsyncImage(
                        model = remember(logo) { lexiaLogo(context, logo, soft = false) },
                        contentDescription = title, contentScale = LogoFit,
                        modifier = Modifier.height(90.dp).widthIn(max = 400.dp), onError = { logoFailed = true }
                    )
                } else if (title.isNotBlank()) {
                    Text(
                        title, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 48.dp).widthIn(max = 900.dp),
                        style = cinemaTitle(42f).copy(textAlign = TextAlign.Center)
                    )
                }
            }
        }
    }

    /** Subtitles come and go softly ([LeXiaSoftSubtitles]); the player's subtitle view is looked for again now and then. */
    @Composable
    private fun SoftSubtitles() {
        LaunchedEffect(Unit) {
            val soft = LeXiaSoftSubtitles()
            try {
                while (true) {
                    window?.decorView?.let { soft.follow(it) }
                    kotlinx.coroutines.delay(1_500)
                }
            } finally {
                soft.stop()
            }
        }
    }

    /** A small copy of what the video shows now, or null (no picture, protected, or nearly black). */
    private suspend fun copyPicture(): android.graphics.Bitmap? {
        val surface = findVideo(window?.decorView ?: return null) ?: return null
        if (surface.width <= 0 || surface.height <= 0) return null
        val out = android.graphics.Bitmap.createBitmap(192, 108, android.graphics.Bitmap.Config.ARGB_8888)
        val ok = when (surface) {
            is android.view.TextureView -> try { surface.getBitmap(out); true } catch (_: Exception) { false }
            is android.view.SurfaceView -> kotlinx.coroutines.suspendCancellableCoroutine { c ->
                try {
                    if (!surface.holder.surface.isValid) { c.resume(false); return@suspendCancellableCoroutine }
                    android.view.PixelCopy.request(surface, out, { r -> if (c.isActive) c.resume(r == android.view.PixelCopy.SUCCESS) },
                        android.os.Handler(android.os.Looper.getMainLooper()))
                } catch (_: Exception) { if (c.isActive) c.resume(false) }
            }
            else -> false
        }
        if (!ok || dark(out)) { out.recycle(); return null }
        return out
    }

    /** The video's own surface: the first SurfaceView or TextureView that is not the subtitles' overlay. */
    private fun findVideo(view: android.view.View): android.view.View? {
        if ((view is android.view.SurfaceView || view is android.view.TextureView) &&
            !view.javaClass.name.contains("Subtitle", ignoreCase = true)) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) findVideo(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    /** Nearly black (a fade, a protected picture): not kept. */
    private fun dark(b: android.graphics.Bitmap): Boolean {
        var sum = 0L
        var n = 0
        var y = 4
        while (y < b.height) {
            var x = 4
            while (x < b.width) {
                val p = b.getPixel(x, y)
                sum += (android.graphics.Color.red(p) + android.graphics.Color.green(p) + android.graphics.Color.blue(p)) / 3
                n++
                x += 12
            }
            y += 12
        }
        return n == 0 || sum / n < 14
    }

    private fun android.graphics.Bitmap.asImageBitmapSafe(): androidx.compose.ui.graphics.ImageBitmap? =
        try { asImageBitmap() } catch (_: Exception) { null }

    /** Draws only the bottom [fill] (0..1) of the content: a level rising like sand in an hourglass. */
    private fun Modifier.risingFill(fill: Animatable<Float, *>): Modifier = this.drawWithContent {
        val top = size.height * (1f - fill.value.coerceIn(0f, 1f))
        clipRect(top = top) { this@drawWithContent.drawContent() }
    }

    /**
     * The credits of a film: a note when a scene is still to come in or after them (TMDB), and
     * "Bunu sevdiysen", three films to go on with, beside the credits as they roll. Geri closes it.
     */
    @Composable
    private fun Credits(viewModel: PlayerViewModel) {
        val scene = LeXiaCinema.creditsScene
        val films = LeXiaCinema.suggestions
        if (scene == 0 && films.isEmpty()) return
        val time = viewModel.playbackTimeline.collectAsState()
        val state by viewModel.uiState.collectAsState()
        // How far the end is, in the steps that matter here: 0 not known, 1 far, 2 a little before the credits,
        // 3 the credits, 4 their last minute and a half.
        val stage by remember {
            derivedStateOf {
                val t = time.value
                val left = t.duration - t.currentPosition
                val window = (t.duration * 0.045).toLong().coerceIn(3 * 60_000L, 8 * 60_000L)
                when {
                    t.duration <= 0 || t.isLive -> 0
                    left > window + 60_000L -> 1
                    left > window -> 2
                    left > 90_000L -> 3
                    else -> 4
                }
            }
        }
        if (stage == 0) return
        val creditsNow = state.activeSkipInterval?.type?.let { it == "movie-credits" || it == "outro" || it == "ed" } == true
        var started by remember { mutableStateOf(false) }
        if (!started && (creditsNow || stage >= 3)) started = true
        if (stage == 1 && !creditsNow) started = false
        val accent = LeXiaCinema.accent.takeIf { it != 0 }?.let { Color(it) } ?: Color(0xFF8AB4FF)

        // The note: twelve seconds when the credits begin.
        var noteShown by remember { mutableStateOf(false) }
        var noteDone by remember { mutableStateOf(false) }
        LaunchedEffect(started) {
            if (started && scene != 0 && !noteDone) {
                noteShown = true
                kotlinx.coroutines.delay(12_000)
                noteShown = false
                noteDone = true
            }
        }
        // The films: after the note, while the credits roll; not over a scene still to come at the very end.
        var panelClosed by remember { mutableStateOf(false) }
        val afterScene = scene and 2 != 0
        val panel = started && films.isNotEmpty() && !panelClosed && !noteShown &&
            (!afterScene || stage in 1..3)
        // The panel comes: the player's controls go, so they neither cover it nor take the remote.
        LaunchedEffect(panel) {
            if (panel && viewModel.uiState.value.showControls)
                viewModel.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnToggleControls)
        }
        Box(Modifier.fillMaxSize()) {
            androidx.compose.animation.AnimatedVisibility(
                noteShown,
                enter = androidx.compose.animation.fadeIn(tween(400)) + androidx.compose.animation.slideInVertically { -it / 2 },
                exit = androidx.compose.animation.fadeOut(tween(400)),
                modifier = Modifier.align(Alignment.TopStart).padding(start = 56.dp, top = 36.dp)
            ) {
                val text = when (scene) {
                    1 -> "Jenerik sırasında bir sahne var"
                    2 -> "Jenerikten sonra bir sahne var · Kapatma"
                    else -> "Jenerikte ve sonrasında sahne var · Kapatma"
                }
                androidx.compose.foundation.layout.Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .background(Color(0xDB141418), androidx.compose.foundation.shape.RoundedCornerShape(24.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.18f), androidx.compose.foundation.shape.RoundedCornerShape(24.dp))
                        .padding(horizontal = 22.dp, vertical = 12.dp)
                ) {
                    Box(Modifier.width(10.dp).height(10.dp).shadow(8.dp, androidx.compose.foundation.shape.CircleShape, ambientColor = accent, spotColor = accent).background(accent, androidx.compose.foundation.shape.CircleShape))
                    androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
                    Text(text, style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White, letterSpacing = 0.2.sp))
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                panel,
                enter = androidx.compose.animation.fadeIn(tween(600)) + androidx.compose.animation.slideInHorizontally { it / 3 },
                exit = androidx.compose.animation.fadeOut(tween(300)),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
            ) {
                SuggestionPanel(films, accent, afterScene, onClose = { panelClosed = true }) { i ->
                    answer(RESULT_SUGGEST, null, null, null, i)
                }
            }
        }
    }

    /**
     * "Bunu sevdiysen": three films as wide scene cards, one under the other, on a dark veil at the
     * right while the credits roll on the left. The chosen card grows with a white rim and a light in
     * the film's colour; ▲ ▼ move between them, nothing leaves the panel.
     */
    @Composable
    private fun SuggestionPanel(
        films: List<LeXiaCinema.Suggestion>,
        accent: Color,
        afterScene: Boolean,
        onClose: () -> Unit,
        onPick: (Int) -> Unit
    ) {
        val focus = remember(films.size) { List(films.size) { androidx.compose.ui.focus.FocusRequester() } }
        // The remote stays with the panel (TV, 10 Aralık: it slipped to the player behind and nothing
        // could be chosen or closed): Geri always closes it; a key while no card holds the focus
        // brings it back to the card last chosen.
        var at by remember { mutableIntStateOf(-1) }
        var last by remember { mutableIntStateOf(0) }
        androidx.compose.runtime.DisposableEffect(Unit) {
            panelKeys = { e ->
                when {
                    e.keyCode == android.view.KeyEvent.KEYCODE_BACK -> {
                        if (e.action == android.view.KeyEvent.ACTION_UP) onClose()
                        true
                    }
                    at < 0 -> {
                        if (e.action == android.view.KeyEvent.ACTION_DOWN) runCatching { focus.getOrNull(last)?.requestFocus() }
                        true
                    }
                    else -> false
                }
            }
            onDispose { panelKeys = null }
        }
        LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(150)
            runCatching { focus.firstOrNull()?.requestFocus() }
        }
        androidx.compose.foundation.layout.Column(
            Modifier
                .fillMaxHeight()
                .width(640.dp)
                .background(Brush.horizontalGradient(listOf(Color.Transparent, Color(0xC7000000), Color(0xEB000000))))
                .padding(start = 150.dp, end = 48.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center
        ) {
            Text("BUNU SEVDİYSEN", style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.4.sp, color = Color.White.copy(alpha = 0.72f)))
            films.forEachIndexed { i, f ->
                androidx.compose.foundation.layout.Spacer(Modifier.height(14.dp))
                SuggestionCard(f, accent, focus[i], focus.getOrNull(i - 1), focus.getOrNull(i + 1), onFocus = { on ->
                    if (on) { at = i; last = i } else if (at == i) at = -1
                }) { onPick(i) }
            }
            androidx.compose.foundation.layout.Spacer(Modifier.height(16.dp))
            Text(
                if (afterScene) "OK: filmin sayfası · Geri: jeneriğe dön, sahne birazdan" else "OK: filmin sayfası · Geri: jeneriğe dön",
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 12.sp, color = Color.White.copy(alpha = 0.5f))
            )
        }
    }

    @Composable
    private fun SuggestionCard(
        film: LeXiaCinema.Suggestion,
        accent: Color,
        focus: androidx.compose.ui.focus.FocusRequester,
        above: androidx.compose.ui.focus.FocusRequester?,
        below: androidx.compose.ui.focus.FocusRequester?,
        onFocus: (Boolean) -> Unit,
        onClick: () -> Unit
    ) {
        var focused by remember { mutableStateOf(false) }
        // OK opens a film only when it was pressed here (a release left over from another press does not).
        var pressed by remember { mutableStateOf(false) }
        val grow by androidx.compose.animation.core.animateFloatAsState(if (focused) 1.04f else 1f, tween(180), label = "card")
        val shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
        Box(
            Modifier
                .width(440.dp)
                .height(150.dp)
                .scale(grow)
                .then(
                    if (focused) Modifier.shadow(28.dp, shape, ambientColor = accent, spotColor = accent)
                    else Modifier
                )
                .clip(shape)
                .background(Color(0xFF1C1C1E))
                .focusRequester(focus)
                .onFocusChanged { focused = it.isFocused; onFocus(it.isFocused) }
                .onPreviewKeyEvent { e ->
                    val k = e.nativeKeyEvent
                    when (k.keyCode) {
                        android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            if (k.action == android.view.KeyEvent.ACTION_DOWN && k.repeatCount == 0) pressed = true
                            if (k.action == android.view.KeyEvent.ACTION_UP && pressed) {
                                pressed = false
                                onClick()
                            }
                            true
                        }
                        // ▲ ▼ between the cards; nothing leaves the panel (the player's controls are not under it).
                        android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                            if (k.action == android.view.KeyEvent.ACTION_DOWN) above?.let { runCatching { it.requestFocus() } }
                            true
                        }
                        android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (k.action == android.view.KeyEvent.ACTION_DOWN) below?.let { runCatching { it.requestFocus() } }
                            true
                        }
                        android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> true
                        else -> false
                    }
                }
                .focusable()
        ) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(film.backdrop.ifBlank { film.poster }).crossfade(true).build(),
                contentDescription = film.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xD9000000), Color(0x4D000000), Color.Transparent))))
            androidx.compose.foundation.layout.Column(Modifier.align(Alignment.BottomStart).padding(start = 18.dp, bottom = 16.dp, end = 18.dp)) {
                Text(
                    film.title,
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Color.White),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (film.line.isNotBlank()) Text(
                    film.line,
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.72f)),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (focused) Box(Modifier.fillMaxSize().border(3.dp, Color.White, shape))
        }
    }

    private fun answer(result: Int, videoId: String?, season: Int?, episode: Int?, suggestion: Int = -1, reason: String? = null) {
        if (isFinishing) return
        answered = true
        if (result == RESULT_FAILED) told = true
        setResult(result, Intent().apply {
            reason?.takeIf { it.isNotBlank() }?.let { putExtra(RESULT_REASON, it.take(400)) }
            if (result == RESULT_FAILED) LeXiaWithheld.explains(playerViewModel?.uiState?.value?.currentStreamUrl, reason)?.let {
                putExtra(RESULT_WITHHELD, it.text)
                putExtra(RESULT_WITHHELD_SHORT, it.short)
            }
            if (suggestion >= 0) putExtra(RESULT_SUGGESTION, suggestion)
            videoId?.let { putExtra(RESULT_VIDEO_ID, it) }
            season?.let { putExtra(RESULT_SEASON, it) }
            episode?.let { putExtra(RESULT_EPISODE, it) }
            if (startMs > 0) putExtra(RESULT_START_MS, startMs)
            playerViewModel?.uiState?.value?.let { st ->
                // Which source this is about, and which episode, when they are not the ones it was opened with.
                if (changed(st) && !st.currentStreamUrl.isNullOrBlank()) {
                    putExtra(RESULT_ON_URL, st.currentStreamUrl)
                    putExtra(RESULT_ON_NAME, st.currentStreamName.orEmpty())
                    putExtra(RESULT_ON_ADDON, st.currentStreamAddonName.orEmpty())
                    putExtra(RESULT_ON_WORDS, st.currentStreamDescription.orEmpty())
                    val what = "${st.currentSeason}:${st.currentEpisode}"
                    if (what != first?.second) putExtra(RESULT_AT, intent.getStringExtra("contentId").orEmpty() + ":" + what)
                }
                if (realHeight > 0 && heightOf == st.currentStreamUrl) putExtra(RESULT_HEIGHT, realHeight)
            }
            stalls.close()
            if (stalls.playedMs > 0) {
                putExtra(RESULT_PLAYED_MS, stalls.playedMs)
                putExtra(RESULT_STALLS, stalls.stalls)
                putExtra(RESULT_STALL_MS, stalls.stallMs)
            }
            lastSubtitleDelay?.let { putExtra(RESULT_SUB_DELAY, it) }
        })
        finish()
    }

    companion object {
        /** When the remote was last touched in the player (uptime ms): LeXia tells by it where the viewer fell asleep. */
        @Volatile
        var lastKeyAt = 0L
        /** How much picture ahead fills the opening's logo to the top (the player starts about there). */
        private const val START_BUFFER_MS = 4_000L
        const val RESULT_FAILED = Activity.RESULT_FIRST_USER
        /** The next episode's sources are looked for this long before the end. */
        private const val NEXT_SOON_MS = 5 * 60 * 1000L
        /** The sound before a start, as a share of full ([SoftSound]). */
        private const val QUIET = 0.1f
        const val RESULT_NEXT = Activity.RESULT_FIRST_USER + 1
        /** A film offered during the credits was chosen; its place in the list is [RESULT_SUGGESTION]. */
        const val RESULT_SUGGEST = Activity.RESULT_FIRST_USER + 2
        /** "Beğenmedim, bırak": LeXia lets go of the film. */
        const val RESULT_LEAVE = Activity.RESULT_FIRST_USER + 3
        const val RESULT_SUGGESTION = "lexia.player.suggestion"
        const val RESULT_VIDEO_ID = "lexia.player.videoId"
        const val RESULT_SEASON = "lexia.player.season"
        const val RESULT_EPISODE = "lexia.player.episode"
        /** With [RESULT_FAILED]: why it would not play (the player's own message, or [REASON_TIMEOUT]). */
        const val RESULT_REASON = "lexia.player.reason"
        /** The security rule kept a header at home and the other site refused: in words, no value ([LeXiaWithheld]). */
        const val RESULT_WITHHELD = "lexia.player.withheld"
        const val RESULT_WITHHELD_SHORT = "lexia.player.withheldShort"
        /** How many milliseconds the source took to start (absent when it never did). */
        const val RESULT_START_MS = "lexia.player.startMs"
        /** The source it was on by then and the episode ("tt…:2:6"), each only when it is not what it was opened with. */
        const val RESULT_ON_URL = "lexia.player.onUrl"
        const val RESULT_ON_NAME = "lexia.player.onName"
        const val RESULT_ON_ADDON = "lexia.player.onAddon"
        const val RESULT_ON_WORDS = "lexia.player.onWords"
        const val RESULT_AT = "lexia.player.at"
        /** After the list of sources closes with nothing chosen, the source before has at least this long left. */
        private const val AFTER_LIST_MS = 5_000L
        const val REASON_TIMEOUT = "lexia:timeout"
        /** With [RESULT_FAILED]: the file's length is far from the film's: another film or episode. */
        const val REASON_WRONG = "lexia:wrong"
        /** The picture's real height in lines. */
        const val RESULT_HEIGHT = "lexia.player.height"
        /** How long the source opened with really played (ms), how often and how long it stopped to load. */
        const val RESULT_PLAYED_MS = "lexia.player.playedMs"
        const val RESULT_STALLS = "lexia.player.stalls"
        const val RESULT_STALL_MS = "lexia.player.stallMs"
        /** A position moving this much further than the clock (or back) is a jump, not playing. */
        private const val SEEK_JUMP_MS = 5_000L
        /** A subtitle meant only for the scenes in another language, by its name. */
        private val FORCED_NAME = Regex("forced|zorunlu|yabanc|foreign|signs|sadece", RegexOption.IGNORE_CASE)
        /** The subtitle timing (ms) when the player closed, if a subtitle was on. */
        const val RESULT_SUB_DELAY = "lexia.player.subDelay"
        /** The film's or episode's known length in minutes (text), for the wrong-file check. */
        const val EXTRA_EXPECT_MIN = "lexia.player.expectMin"
        /** The site's usual subtitle timing in ms (text), used when this video has none saved. */
        const val EXTRA_SITE_SUB_DELAY = "lexia.player.siteSubDelay"
        /** Milliseconds to wait for the picture before giving up on a remembered source. */
        const val EXTRA_QUICK_FAIL = "lexia.player.quickFail"
        /** [RESCUE_MANUAL]: the viewer chose this source on the page; LeXia does not switch it by itself ([LeXiaRescue]). */
        const val EXTRA_RESCUE = "lexia.player.rescue"
        const val RESCUE_MANUAL = "manual"
        /** The film's age band ("13+", "18+"…), shown on the opening content card. */
        const val EXTRA_AGE = "lexia.player.age"
        /** What the source is, as badge words ("4K|Dolby Vision|Atmos 5.1|TR DUBLAJ"), shown under the opening's logo. */
        const val EXTRA_BADGES = "lexia.player.badges"
        /** "wide" or "dialogue": the film's character for its sound ([LeXiaSoundNow]: heard with "Filme göre ses" on); absent as mixed. */
        const val EXTRA_SOUND = "lexia.player.sound"
        /** The marks an episode ends with. */
        private val ENDINGS = com.nuvio.tv.ui.screens.player.PlayerNextEpisodeRules.OUTRO_SEGMENT_TYPES

        /** LeXia's record of where films stop; set before [intent] is started. */
        @Volatile
        var progress: LeXiaProgress? = null

        /** As Nuvio's Screen.Player.createRoute encodes the text arguments. */
        private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        /**
         * The player for [streamUrl]. [contentId] is the title's id ("tt…" or "tmdb:…"), [videoId] the
         * episode's ("tt…:2:5") or the film's; [headers] go with every request, as the source asked.
         */
        fun intent(
            context: Context,
            streamUrl: String,
            title: String,
            contentId: String,
            contentType: String,
            videoId: String,
            season: Int? = null,
            episode: Int? = null,
            episodeTitle: String? = null,
            year: String? = null,
            poster: String? = null,
            backdrop: String? = null,
            logo: String? = null,
            headers: Map<String, String> = emptyMap(),
            streamName: String? = null,
            addonName: String? = null,
            streamDescription: String? = null,
            filename: String? = null,
            /** What the provider says the source is ("hls"), for an address that does not show it. */
            streamType: String? = null,
            bingeGroup: String? = null,
            startFromBeginning: Boolean = false,
            /** Subtitles that come with this source, offered beside the add-on ones (as Nuvio does). */
            subtitles: List<com.nuvio.tv.domain.model.Subtitle> = emptyList()
        ): Intent {
            com.nuvio.tv.ui.screens.player.StreamSidecarSubtitles.set(streamUrl, subtitles)
            val raw = mapOf(
                "streamUrl" to streamUrl,
                "contentId" to contentId,
                "contentType" to contentType,
                "videoId" to videoId,
                "season" to season?.toString(),
                "episode" to episode?.toString(),
                "bingeGroup" to bingeGroup,
                "startFromBeginning" to startFromBeginning.toString(),
                "launchStartedAtMs" to System.currentTimeMillis().toString()
            )
            val encoded = mapOf(
                "title" to title,
                "contentName" to title,
                "streamName" to streamName,
                "year" to year,
                "headers" to headers.takeIf { it.isNotEmpty() }?.let { JSONObject(it).toString() },
                "poster" to poster,
                "backdrop" to backdrop,
                "logo" to logo,
                "episodeTitle" to episodeTitle,
                "addonName" to addonName,
                "streamDescription" to streamDescription,
                "filename" to filename,
                "streamType" to streamType
            )
            return Intent(context, LeXiaPlayerActivity::class.java).apply {
                raw.forEach { (key, value) -> if (!value.isNullOrEmpty()) putExtra(key, value) }
                encoded.forEach { (key, value) -> if (!value.isNullOrEmpty()) putExtra(key, encode(value)) }
            }
        }
    }
}
