package com.nuvio.tv

import com.nuvio.tv.data.local.InternalPlayerEngine
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.tv.material3.Text
import com.nuvio.tv.domain.model.ProxyHeaders
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.ui.screens.player.PlayerEvent
import com.nuvio.tv.ui.screens.player.PlayerViewModel
import com.nuvio.tv.ui.screens.player.isUsingMpvEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Runs [LeXiaRescue] in the player: watches, decides, test-reads the candidates, switches, checks
 * that the new picture really moves, and tells LeXia's source page what happened. [auto] is false
 * when the viewer chose the source on the page themselves: then LeXia only says the source stalls.
 */
@Composable
internal fun LeXiaRescueRunner(viewModel: PlayerViewModel, context: Context, auto: Boolean) {
    var status by LeXiaRescueNote.said
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { LeXiaRescueNote.said.value = null; LeXiaLineBack.waiting.value = LeXiaLineBack.Wait.NO } }
    val policy = remember { LeXiaRescue.Policy { android.os.SystemClock.elapsedRealtime() } }
    val run = remember { RescueRun() }
    val engine = remember { LeXiaKeepEngine(viewModel.controller) }
    LaunchedEffect(Unit) { if (!auto) policy.chosenByHand() }
    // Before a source has played its first error may come at any moment, and must find [engine] there; also while
    // LeXia itself tries others.
    LaunchedEffect(Unit) {
        var unmade = ""
        while (true) {
            val st = viewModel.uiState.value
            // Another source chosen while the engine was being changed: that change, late, still named the other engine. The
            // page showed that one's empty picture over the film, and asked it for the place. (Every change of the engine
            // lets the player go first: one that loads or plays is the one in use.)
            val c = viewModel.controller
            if ((st.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER || c.currentInternalPlayerEngine == InternalPlayerEngine.MVP_PLAYER) &&
                viewModel.exoPlayer?.playbackState.let { it == Player.STATE_BUFFERING || it == Player.STATE_READY }) {
                c.currentInternalPlayerEngine = InternalPlayerEngine.EXOPLAYER
                c.runtimeInternalPlayerEngineOverride = null
                c._uiState.update { it.copy(internalPlayerEngine = InternalPlayerEngine.EXOPLAYER) }
            }
            val mpv = runCatching { viewModel.controller.isUsingMpvEngine() }.getOrDefault(false)
            engine.look(if (mpv) null else viewModel.exoPlayer, mpv, st.currentStreamUrl.orEmpty(),
                st.isPlaying && !st.isBuffering && !st.showLoadingOverlay && st.error == null)
            // The player could not even be made for it (no error of a player's, so [engine] heard none): the other engine, once.
            if (st.error != null && !mpv && unmade != st.currentStreamUrl && viewModel.controller.lastPlaybackIssueError?.let { it.errorCode == null } == true) {
                unmade = st.currentStreamUrl.orEmpty()
                viewModel.onEvent(PlayerEvent.OnSwitchToMpvPlayer)
            }
            // (At once with another source: one that is gone says so within a tenth of a second.)
            if (engine.played || st.error != null) withTimeoutOrNull(300) { viewModel.uiState.first { it.currentStreamUrl != st.currentStreamUrl } } else delay(30)
        }
    }

    // A source chosen in the player's own "Kaynak" panel: the viewer's choice, not LeXia's. (A link
    // the player renews by itself, or the next episode, is not a choice.) Another episode: a fresh count.
    LaunchedEffect(Unit) {
        var panelAt = Long.MIN_VALUE / 2
        viewModel.uiState.collect { st ->
            val now = android.os.SystemClock.elapsedRealtime()
            if (st.showSourcesPanel || st.showEpisodesPanel) panelAt = now
            val what = "${st.currentSeason}:${st.currentEpisode}"
            if (run.what.isNotEmpty() && what != run.what) {
                policy.newTitle(keepManual = !auto)
                run.tried.clear()
                run.place.forget()
                run.fruitless = 0
            }
            run.what = what
            LeXiaRescue.at = what
            val url = st.currentStreamUrl.orEmpty()
            if (url.isBlank()) return@collect
            if (run.url.isNotEmpty() && url != run.url && url != run.switchingTo && !run.busy &&
                now - panelAt < 60_000L && what == run.what) policy.chosenByHand()
            run.url = url
        }
    }
    // Jumps (the remote, "Devam et", the place kept after a switch) are not stalls.
    LaunchedEffect(Unit) {
        var lastPos = -1L
        var lastAt = 0L
        viewModel.playbackTimeline.collect { t ->
            val now = android.os.SystemClock.elapsedRealtime()
            val moved = t.currentPosition - lastPos
            if (lastPos >= 0 && (moved > (now - lastAt) + 5_000L || moved < -5_000L)) policy.seeked()
            lastPos = t.currentPosition
            lastAt = now
            if (viewModel.uiState.value.let { it.isPlaying && !it.isBuffering && !it.showLoadingOverlay }) run.place.played(t.currentPosition, now)
        }
    }

    LaunchedEffect(Unit) {
        var brokenSince = -1L
        var audioTried = false
        var playedAt = -1L
        var seen: String? = null
        while (true) {
            // Once a second, and at once on an error: until the line is known to be gone the card says it is the source.
            withTimeoutOrNull(1_000) { viewModel.uiState.first { it.error != null && it.error != seen } }
            val st = viewModel.uiState.value
            seen = st.error
            if (run.busy) continue
            val t = viewModel.playbackTimeline.value
            if (t.isLive) continue
            val mpv = runCatching { viewModel.controller.isUsingMpvEngine() }.getOrDefault(false)
            val exo = if (mpv) null else viewModel.exoPlayer
            val loading = st.isBuffering || st.showLoadingOverlay
            // The other engine (mpv) has no ExoPlayer: its pause is "not playing, not loading". Its
            // pause screen does not come while a panel is open, so that alone was not enough: a
            // pause with the sound panel open looked frozen and the source was switched under it.
            val paused = (if (mpv) !st.isPlaying && !loading else exo?.playWhenReady == false) || st.showPauseOverlay
            val seeking = st.showSeekOverlay || st.pendingSeekPosition != null || st.pendingPreviewSeekPosition != null
            if (seeking) policy.seeked()
            val now = android.os.SystemClock.elapsedRealtime()
            if (st.isPlaying && !loading && playedAt < 0) playedAt = now
            // Broken after it played: an error the player's own recovery did not clear in a few
            // seconds (the file reader's own fault is left to ReaderRescue), or no picture or no
            // sound at all a while after the film started.
            val error = st.error != null && !LeXiaResume.readerFault(st.error)
            var broken = false
            if (playedAt > 0 && now - playedAt > 15_000L && exo != null && st.isPlaying && !loading) {
                val tracks = runCatching { exo.currentTracks }.getOrNull()
                val noPicture = tracks != null && !tracks.isEmpty && !tracks.isTypeSelected(androidx.media3.common.C.TRACK_TYPE_VIDEO)
                val noSound = tracks != null && !tracks.isEmpty && !tracks.isTypeSelected(androidx.media3.common.C.TRACK_TYPE_AUDIO)
                if (noSound && !audioTried && st.audioTracks.size > 1) {
                    // Another sound of the same file first (the film's own, Türkçe first): no need to change the source.
                    audioTried = true
                    val other = st.audioTracks.filter { it.index != st.selectedAudioTrackIndex }
                        .sortedWith(compareBy({ com.nuvio.tv.ui.screens.player.LeXiaMainSound.aside(it.name) != null },
                            { !com.nuvio.tv.ui.screens.player.isTurkish(it.language) }))
                        .firstOrNull()
                    if (other != null) viewModel.onEvent(PlayerEvent.OnSelectAudioTrack(other.index))
                } else if (noPicture || noSound) {
                    broken = true
                }
            }
            if (error && playedAt > 0) {
                if (brokenSince < 0) brokenSince = now
                if (now - brokenSince > 5_000L) broken = true
            } else if (!broken) {
                brokenSince = -1L
            }
            val online = online(context)
            val need = policy.on(paused && !error, loading, t.currentPosition, online, broken)
            // The line went, not the source (or no other source answered either): the same one again once it does.
            if (error && playedAt > 0 && run.fruitless < LeXiaLineBack.MAX_FRUITLESS && !viewerPaused(viewModel) &&
                (!online || broken && need != LeXiaRescue.Need.RESCUE && LeXiaLineBack.ofLine(st.error))) {
                waitForLine(viewModel, context, run)
                brokenSince = -1L
                // The wait was the line's: no stall of this source.
                if (viewModel.uiState.value.error == null) policy.rest(30_000L)
                continue
            }
            when (need) {
                LeXiaRescue.Need.NOTHING -> Unit
                LeXiaRescue.Need.OFFLINE -> {
                    status = "İnternet bağlantısı yok  ·  gelince film sürecek"
                    policy.rest(60_000L)
                    // (An error meanwhile is seen at once: the card over the film speaks then.)
                    withTimeoutOrNull(4_000) { viewModel.uiState.first { it.error != null } }
                    status = null
                }
                LeXiaRescue.Need.ADVISE -> {
                    status = "Bu kaynak takılıyor  ·  Kaynak menüsünden başkası seçilebilir"
                    policy.rest(LeXiaRescue.REST_MS * 3)
                    delay(5_000); status = null
                }
                LeXiaRescue.Need.RESCUE -> {
                    val switches = policy.switches
                    run.busy = true
                    LeXiaRescue.switching = true
                    try {
                        rescue(viewModel, context, policy, run, broken) { status = it }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        policy.rest(LeXiaRescue.REST_MS)
                    } finally {
                        run.busy = false
                        LeXiaRescue.switching = false
                        run.switchingTo = ""
                    }
                    // (Still the same source, still its error: it has played.)
                    if (policy.switches != switches || viewModel.uiState.value.error == null) playedAt = -1L
                    brokenSince = -1L
                    audioTried = false
                    delay(3_000); status = null
                }
            }
        }
    }

    // Over what stands at the foot: the controls (the film's name, the bar), or the bar and its time while skipping.
    val under by remember { viewModel.uiState.map { if (it.showControls) 2 else if (it.showSeekOverlay) 1 else 0 }.distinctUntilChanged() }.collectAsState(0)
    val lift = animateFloatAsState(when (under) { 2 -> 146f; 1 -> 84f; else -> 0f }, tween(220), label = "note")
    Box(Modifier.fillMaxSize().graphicsLayer { translationY = -lift.value.dp.toPx() }, contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(status != null, enter = fadeIn(tween(400)), exit = fadeOut(tween(600))) {
            Text(
                status.orEmpty(),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(bottom = 54.dp)
                    .widthIn(max = 900.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.62f), Color.Black.copy(alpha = 0.48f))))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(22.dp))
                    .padding(horizontal = 22.dp, vertical = 10.dp),
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.94f), letterSpacing = 0.3.sp)
            )
        }
    }
}

/** What is said at the foot of the film: no internet, a source that stalls, the one it goes on from. */
object LeXiaRescueNote {
    val said = mutableStateOf<String?>(null)
}

private class RescueRun {
    @Volatile var busy = false
    var url = ""
    var what = ""
    var switchingTo = ""
    val tried = mutableSetOf<String>()
    /** Where the film really played last. */
    val place = LeXiaPlace()
    /** Times the source answered again and still did not play. */
    var fruitless = 0
}

/**
 * The film stands with an error of the line: waits, the card saying so, until the source answers, and starts it again
 * from the same minute. Comes back when it plays, or is given up, or after [LeXiaRescue.REST_MS] with the TV online
 * (another source may do by then).
 */
private suspend fun waitForLine(viewModel: PlayerViewModel, context: Context, run: RescueRun) {
    val url = viewModel.getCurrentStreamUrl()
    val source = LeXiaRescue.Option(url, viewModel.getCurrentHeaders(), "", "", "")
    val clock = { android.os.SystemClock.elapsedRealtime() }
    var since = clock()
    var looks = 0
    var refused = 0
    try {
        while (viewModel.uiState.value.error != null && viewModel.getCurrentStreamUrl() == url) {
            val online = online(context)
            LeXiaLineBack.waiting.value = if (online) LeXiaLineBack.Wait.SOURCE else LeXiaLineBack.Wait.LINE
            if (!online) { looks = 0; since = clock() }
            delay(if (online) LeXiaLineBack.lookMs(looks++) else LeXiaLineBack.LINE_MS)
            // Behind another page (or the TV asleep) nothing starts by itself.
            if (!online || (context as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) == false) continue
            val p = withContext(Dispatchers.IO) { probe(source) }
            refused = if (p.refused) refused + 1 else 0
            if (refused >= LeXiaLineBack.MAX_REFUSED) { run.fruitless = LeXiaLineBack.MAX_FRUITLESS; return }
            if (p.ok) {
                if (viewModel.uiState.value.error != null && viewModel.getCurrentStreamUrl() == url) startAgain(viewModel, run)
                return
            }
            if (clock() - since > LeXiaRescue.REST_MS) return
        }
    } finally {
        LeXiaLineBack.waiting.value = LeXiaLineBack.Wait.NO
    }
}

/** The same source from the minute it stood at, until it plays or says no again. */
private suspend fun startAgain(viewModel: PlayerViewModel, run: RescueRun) {
    val place = run.place.at
    val began = android.os.SystemClock.elapsedRealtime()
    run.fruitless++
    // Tried again by itself the player begins anew: the place goes along.
    if (place > 0L) viewModel.controller._uiState.update { it.copy(pendingSeekPosition = place) }
    viewModel.onEvent(PlayerEvent.OnRetry)
    while (android.os.SystemClock.elapsedRealtime() - began < LeXiaRescue.VERIFY_MS * 2) {
        delay(300)
        val st = viewModel.uiState.value
        if (st.error != null) return
        if (!st.isPlaying || st.isBuffering || st.showLoadingOverlay) continue
        // It counts as playing once it has for a while: a source that answers and stops at once is not begun for ever.
        if (withTimeoutOrNull(20_000) { viewModel.uiState.first { it.error != null } } == null) run.fruitless = 0
        return
    }
}

private fun online(context: Context): Boolean = try {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
    val caps = cm.getNetworkCapabilities(cm.activeNetwork)
    caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
} catch (_: Exception) {
    true
}

/** One rescue: candidates, test reads, the switch, the check; the old source back when all fail. */
private suspend fun rescue(
    viewModel: PlayerViewModel,
    context: Context,
    policy: LeXiaRescue.Policy,
    run: RescueRun,
    broken: Boolean,
    say: (String?) -> Unit
) {
    // Opened without LeXia's source page behind it: nothing to switch to.
    if (LeXiaRescue.options == null) {
        policy.giveUp()
        return
    }
    say(if (broken) "Kaynakta sorun var  ·  aynı dakikadan başka kaynak hazırlanıyor" else "Görüntü takılıyor  ·  daha akıcı bir kaynak hazırlanıyor")
    val oldUrl = viewModel.getCurrentStreamUrl()
    val oldHeaders = viewModel.getCurrentHeaders()
    val st0 = viewModel.uiState.value
    run.tried.add(oldUrl)
    var options = withContext(Dispatchers.IO) { ask(oldUrl, run.tried) }
    if (options.isEmpty() && LeXiaRescue.options != null) {
        // The search left behind waits while a film plays (pauseSearches): for a short while,
        // only now, it may go on so a candidate can come.
        val wasPaused = LeXiaNuvio.searchesPaused
        LeXiaNuvio.pauseSearches(context, false)
        try {
            val end = android.os.SystemClock.elapsedRealtime() + LeXiaRescue.SEARCH_MS
            while (options.isEmpty() && android.os.SystemClock.elapsedRealtime() < end) {
                delay(3_000)
                options = withContext(Dispatchers.IO) { ask(oldUrl, run.tried) }
            }
        } finally {
            if (wasPaused) LeXiaNuvio.pauseSearches(context, true)
        }
    }
    if (options.isEmpty()) {
        say("Daha iyi bir kaynak bulunamadı")
        policy.rest(LeXiaRescue.REST_MS)
        return
    }
    // Test reads while the old source still plays: the first that answers well is taken.
    val probes = mutableListOf<LeXiaRescue.Probe>()
    val good = mutableListOf<LeXiaRescue.Option>()
    for (o in options.take(4)) {
        val p = withContext(Dispatchers.IO) { probe(o) }
        probes.add(p)
        if (p.refused) {
            run.tried.add(o.url)
            LeXiaRescue.report?.let { r -> runCatching { r(o, false, LeXiaRescue.REASON_DEAD, 0L) } }
        }
        if (p.ok && (p.rate == 0L || p.rate >= LeXiaRescue.GOOD_RATE)) good.add(o)
        if (good.size >= LeXiaRescue.MAX_TRIES) break
    }
    when (LeXiaRescue.diagnose(online(context), probes)) {
        LeXiaRescue.Verdict.NETWORK -> {
            say("İnternet yavaşladı  ·  kaynak değiştirmek düzeltmez")
            policy.rest(LeXiaRescue.REST_MS)
            return
        }
        LeXiaRescue.Verdict.NONE -> {
            say("Daha iyi bir kaynak bulunamadı")
            // Servers that asked to wait (Retry-After) are not asked again sooner.
            policy.rest(LeXiaRescue.restAfter(probes))
            return
        }
        LeXiaRescue.Verdict.SOURCE -> Unit
    }
    // It broke while another answers well: not gone back to by itself.
    if (broken) LeXiaRescue.report?.let { r ->
        runCatching { r(LeXiaRescue.Option(oldUrl, oldHeaders, st0.currentStreamName.orEmpty(), st0.currentStreamAddonName.orEmpty(), ""), false, LeXiaRescue.REASON_LEFT, 0L) }
    }
    if (good.isEmpty()) good.addAll(options.filter { it.url !in run.tried }.take(1))
    // The viewer paused while LeXia looked: nothing is changed under them.
    val stNow = viewModel.uiState.value
    val mpvPaused = runCatching { viewModel.controller.isUsingMpvEngine() }.getOrDefault(false) &&
        !stNow.isPlaying && !stNow.isBuffering && !stNow.showLoadingOverlay
    if (mpvPaused || stNow.showPauseOverlay || (!mpvPaused && viewModel.exoPlayer?.playWhenReady == false)) {
        say(null)
        policy.rest(30_000L)
        return
    }
    for (o in good.take(LeXiaRescue.MAX_TRIES)) {
        say("Daha akıcı kaynağa geçiliyor  ·  aynı dakikadan")
        run.tried.add(o.url)
        val (ok, reason, ms) = switchAndCheck(viewModel, run, o)
        if (reason == PAUSED) {
            // The viewer paused while the new source was being checked: it is not judged (not
            // reported as failed, the old source does not come back under them, no more tries).
            policy.switched()
            say(null)
            return
        }
        LeXiaRescue.report?.let { r -> runCatching { r(o, ok, reason, ms) } }
        policy.switched()
        if (ok) {
            say("Yeni kaynakta sürüyor  ·  ${(com.nuvio.tv.ui.screens.player.lexiaSource(o.name) ?: com.nuvio.tv.ui.screens.player.lexiaSource(o.addonName)).orEmpty().take(40)}")
            return
        }
        if (policy.givenUp) break
    }
    // Every candidate failed: the old source again, from the same minute (it stalled, it did not die).
    if (!broken && oldUrl.isNotBlank()) {
        say("Yeni kaynak açılmadı  ·  önceki kaynağa dönülüyor")
        val back = LeXiaRescue.Option(oldUrl, oldHeaders, st0.currentStreamName.orEmpty(), "", "")
        switchAndCheck(viewModel, run, back)
    } else {
        say("Başka kaynak açılmadı")
    }
    policy.giveUp()
}

private fun ask(current: String, tried: Set<String>): List<LeXiaRescue.Option> = try {
    LeXiaRescue.options?.invoke(current, tried.toSet()).orEmpty().filter { it.url.isNotBlank() && it.url !in tried }
} catch (_: Exception) {
    emptyList()
}

/** [switchAndCheck]'s reason when the viewer paused during the check (nothing was judged). */
private const val PAUSED = "rescue:paused"

/** The viewer paused the player (their own pause, not a load). */
private fun viewerPaused(viewModel: PlayerViewModel): Boolean =
    viewModel.uiState.value.showPauseOverlay ||
        runCatching { viewModel.controller.userPausedManually }.getOrDefault(false)

/**
 * Switches to [o] in the player and waits until its picture really moves (ok, reason, ms). When
 * the viewer pauses during the check, it stops with [PAUSED]: a paused picture does not move, and
 * that is not the source's fault.
 */
private suspend fun switchAndCheck(viewModel: PlayerViewModel, run: RescueRun, o: LeXiaRescue.Option): Triple<Boolean, String, Long> {
    run.switchingTo = o.url
    val began = android.os.SystemClock.elapsedRealtime()
    viewModel.onEvent(PlayerEvent.OnSourceStreamSelected(o.toStream()))
    var firstPos = -1L
    var movingSince = -1L
    while (android.os.SystemClock.elapsedRealtime() - began < LeXiaRescue.VERIFY_MS) {
        delay(500)
        val st = viewModel.uiState.value
        if (st.currentStreamUrl != o.url) continue
        if (viewerPaused(viewModel)) return Triple(false, PAUSED, 0L)
        if (st.error != null && android.os.SystemClock.elapsedRealtime() - began > 3_000L) {
            return Triple(false, LeXiaRescue.REASON_ERROR, 0L)
        }
        val pos = viewModel.playbackTimeline.value.currentPosition
        val playing = st.isPlaying && !st.isBuffering && !st.showLoadingOverlay
        if (!playing) { movingSince = -1L; continue }
        if (movingSince < 0) { movingSince = android.os.SystemClock.elapsedRealtime(); firstPos = pos; continue }
        // The minute moves for two seconds, with a picture and a sound: it really plays.
        if (pos - firstPos >= 1_500L && android.os.SystemClock.elapsedRealtime() - movingSince >= 2_000L) {
            val exo = viewModel.exoPlayer
            val tracks = exo?.let { runCatching { it.currentTracks }.getOrNull() }
            val whole = tracks == null || tracks.isEmpty ||
                (tracks.isTypeSelected(androidx.media3.common.C.TRACK_TYPE_VIDEO) && tracks.isTypeSelected(androidx.media3.common.C.TRACK_TYPE_AUDIO))
            return if (whole) Triple(true, "", movingSince - began) else Triple(false, LeXiaRescue.REASON_BROKEN, 0L)
        }
    }
    return Triple(false, LeXiaRescue.REASON_NO_START, 0L)
}

private fun LeXiaRescue.Option.toStream(): Stream = Stream(
    name = name,
    title = null,
    description = description,
    url = url,
    ytId = null,
    infoHash = null,
    fileIdx = null,
    externalUrl = null,
    behaviorHints = StreamBehaviorHints(
        notWebReady = null,
        bingeGroup = null,
        countryWhitelist = null,
        proxyHeaders = if (headers.isEmpty()) null else ProxyHeaders(request = headers, response = null),
        videoSize = sizeBytes.takeIf { it > 0 },
        filename = fileName.ifBlank { null }
    ),
    addonName = addonName,
    addonLogo = null,
    declaredType = streamType.ifBlank { null }
)

/**
 * A small test read: the first half megabyte (at most three seconds). Enough to tell a dead link
 * (an HTTP error), a busy server (429, 5xx: not dead), a slow line and a good source apart; nothing
 * more is downloaded. It goes through the player's own client, so it follows the player's rules
 * (certificates, login headers only on their own site) and reaches home servers as the player does.
 */
private fun probe(o: LeXiaRescue.Option): LeXiaRescue.Probe {
    val began = System.currentTimeMillis()
    val url = o.url.toHttpUrlOrNull() ?: return LeXiaRescue.Probe(false, false, 0L, 0L)
    return try {
        val client = LeXiaPlaybackSecurity.httpClient(o.headers).newBuilder()
            .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(9, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val request = okhttp3.Request.Builder().url(url)
            .header("Range", "bytes=0-524287")
            .apply {
                if (o.headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                    header("User-Agent", com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
                }
            }
            .build()
        client.newCall(request).execute().use { response ->
            val code = response.code
            if (code >= 400) {
                val busy = LeXiaRescue.busyStatus(code)
                val wait = if (busy) LeXiaRescue.retryAfterMs(response.header("Retry-After")) else 0L
                return LeXiaRescue.Probe(false, !busy, 0L, System.currentTimeMillis() - began, busy, wait)
            }
            val type = response.header("Content-Type").orEmpty().lowercase()
            if ("mpegurl" in type || o.url.substringBefore('?').endsWith(".m3u8")) {
                val ms = System.currentTimeMillis() - began
                return LeXiaRescue.Probe(ms < 4_000L, false, 0L, ms)
            }
            if (type.startsWith("text/html")) return LeXiaRescue.Probe(false, true, 0L, System.currentTimeMillis() - began)
            val buf = ByteArray(32 * 1024)
            var read = 0L
            val readFrom = System.currentTimeMillis()
            response.body?.byteStream()?.use { input ->
                while (read < 524_288L && System.currentTimeMillis() - readFrom < 3_000L) {
                    val n = input.read(buf)
                    if (n < 0) break
                    read += n
                }
            }
            val secs = (System.currentTimeMillis() - readFrom).coerceAtLeast(50L) / 1000.0
            val rate = (read / secs).toLong()
            LeXiaRescue.Probe(read >= 64 * 1024, false, rate.coerceAtLeast(1L), System.currentTimeMillis() - began)
        }
    } catch (_: java.io.IOException) {
        // Timeouts, a dropped line, a certificate refused: not a dead link.
        LeXiaRescue.Probe(false, false, 0L, System.currentTimeMillis() - began)
    } catch (_: Exception) {
        LeXiaRescue.Probe(false, true, 0L, System.currentTimeMillis() - began)
    }
}
