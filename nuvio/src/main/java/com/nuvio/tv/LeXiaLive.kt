// LeXia: live TV in LeXia's player. Not Nuvio code.
package com.nuvio.tv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue

/**
 * Live TV: the channels the player can move between, handed over by LeXia's Canlı TV page before
 * the player starts. ▲ or ▼ opens them at the top of the picture (as Apple TV's channel panel),
 * CH+ / CH− change the channel at once; the player then answers [LeXiaPlayerActivity.RESULT_CHANNEL]
 * and LeXia opens the chosen channel with its own sources.
 */
object LeXiaLive {

    /** One channel in the panel. [image] is the programme's picture or the channel's logo; [logoOnly] when it is the logo. */
    class Item(
        val key: String,
        val name: String,
        val title: String,
        val line: String,
        val image: String,
        val logoOnly: Boolean,
        /** How far the programme on now has gone, 0–1; negative when unknown. */
        val progress: Float
    )

    /** The channels of the tab the player was opened from, in order, and the one playing. */
    @Volatile var items: List<Item> = emptyList()
    @Volatile var current: String = ""
    /** The tab's name above the channels ("Spor", "Favoriler"). */
    @Volatile var group: String = ""

    /** One way to open a channel: an address and the headers it wants. */
    class Candidate(val url: String, val headers: Map<String, String>, val label: String)

    /**
     * LeXia's side, set before the player starts. [resolver] runs off the main thread and gives the
     * channel's [attempt]th way to open it (a fresh link each time), or null when there is none
     * that far; [onPlaying] is told when a channel really plays; [keepAlive] runs every minute while
     * watching (the subscription's session); [prefetch] gets a channel ready before it is chosen.
     */
    @Volatile var resolver: ((key: String, attempt: Int) -> Candidate?)? = null
    @Volatile var onPlaying: ((String) -> Unit)? = null
    @Volatile var keepAlive: (() -> Unit)? = null
    @Volatile var prefetch: ((String) -> Unit)? = null

    fun indexOf(key: String): Int = items.indexOfFirst { it.key == key }

    /** The channel [step] away from the one playing (CH+ is +1), round the list. */
    fun neighbour(step: Int): Item? {
        val list = items
        if (list.size < 2) return null
        val at = indexOf(current).coerceAtLeast(0)
        return list[((at + step) % list.size + list.size) % list.size]
    }

    @Composable
    fun Panel(chosen: Int) {
        val list = items
        if (list.isEmpty()) return
        val state = rememberLazyListState(initialFirstVisibleItemIndex = (chosen - 1).coerceAtLeast(0))
        LaunchedEffect(chosen) {
            val first = state.firstVisibleItemIndex
            val shown = state.layoutInfo.visibleItemsInfo.size.coerceAtLeast(4)
            if (chosen < first + 1 || chosen > first + shown - 2) state.animateScrollToItem((chosen - 1).coerceAtLeast(0))
        }
        val shape = RoundedCornerShape(28.dp)
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(start = 32.dp, end = 32.dp, top = 22.dp)
                    .fillMaxWidth()
                    .shadow(30.dp, shape)
                    .clip(shape)
                    .background(Color(0xD91C1C20))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), shape)
                    .padding(top = 16.dp, bottom = 18.dp)
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 26.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Kanallar",
                        style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White),
                        modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = 0.2f)).padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                    if (group.isNotBlank()) Text(
                        group,
                        style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.6f)),
                        modifier = Modifier.padding(start = 14.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "◀ ▶ seç  ·  OK aç  ·  Geri kapat",
                        style = TextStyle(fontSize = 12.sp, color = Color.White.copy(alpha = 0.45f))
                    )
                }
                LazyRow(
                    state = state,
                    contentPadding = PaddingValues(horizontal = 26.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 18.dp)
                ) {
                    itemsIndexed(list, key = { _, it -> it.key }) { i, item -> Tile(item, i == chosen, item.key == current) }
                }
            }
        }
    }

    @Composable
    private fun Tile(item: Item, focused: Boolean, playing: Boolean) {
        val grow by animateFloatAsState(if (focused) 1.07f else 1f, tween(160), label = "tile")
        val shape = RoundedCornerShape(12.dp)
        Column(Modifier.width(200.dp)) {
            Box(
                Modifier
                    .padding(top = 6.dp)
                    .width(200.dp)
                    .height(112.dp)
                    .scale(grow)
                    .then(if (focused) Modifier.shadow(22.dp, shape) else Modifier)
                    .clip(shape)
                    .background(Brush.linearGradient(listOf(Color(0xFF2A2D36), Color(0xFF15161B))))
                    .then(if (focused) Modifier.border(3.dp, Color.White, shape) else Modifier)
            ) {
                if (item.image.isNotBlank()) AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current).data(item.image).crossfade(true).build(),
                    contentDescription = item.name,
                    contentScale = if (item.logoOnly) ContentScale.Fit else ContentScale.Crop,
                    modifier = if (item.logoOnly) Modifier.fillMaxSize().padding(horizontal = 38.dp, vertical = 26.dp) else Modifier.fillMaxSize()
                ) else Text(
                    item.name,
                    style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White, textAlign = TextAlign.Center),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 12.dp)
                )
                if (playing) Text(
                    "İZLENİYOR",
                    style = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.6.sp, color = Color.Black),
                    modifier = Modifier.padding(8.dp).clip(RoundedCornerShape(5.dp)).background(Color.White).padding(horizontal = 6.dp, vertical = 2.dp)
                )
                if (item.progress >= 0f) Box(
                    Modifier.align(Alignment.BottomStart).padding(start = 9.dp, end = 9.dp, bottom = 8.dp).fillMaxWidth().height(3.dp)
                        .clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.3f))
                ) {
                    Box(Modifier.fillMaxWidth(item.progress.coerceIn(0.02f, 1f)).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White))
                }
            }
            Text(
                item.title.ifBlank { item.name },
                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.dp)
            )
            Text(
                item.line,
                style = TextStyle(fontSize = 11.5.sp, color = Color.White.copy(alpha = 0.55f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/**
 * What keeps a live channel playing, stronger than a film's playback: a stall or an error never
 * ends it. The player is given a fresh link for the same channel (a subscription's links expire),
 * then the channel's other sources, round and round with growing pauses; only when every way
 * failed for a while does it say so and open the channel list. A channel left far behind live
 * goes back to live. Channels change in place, without closing the player.
 */
@androidx.media3.common.util.UnstableApi
class LeXiaLiveController(
    private val vm: com.nuvio.tv.ui.screens.player.PlayerViewModel,
    private val scope: kotlinx.coroutines.CoroutineScope
) {
    /** The chosen tile while the channel list is open; -1 when it is closed. */
    var panel by androidx.compose.runtime.mutableStateOf(-1)
    /** A short word in the corner ("Yeniden bağlanıyor…"); empty when all is well. */
    var note by androidx.compose.runtime.mutableStateOf("")
    /** The channel card shows until this time (elapsed ms). */
    var cardUntil by androidx.compose.runtime.mutableStateOf(now() + CARD_MS)
    var current by androidx.compose.runtime.mutableStateOf(LeXiaLive.current)
        private set
    var panelTouched = now()

    private var attempt = 0
    private var rounds = 0
    private var busy = false
    private var started = false
    private var switchedAt = now()
    private var lastGood = now()
    private var retryAt = 0L
    /** The last time more of the stream arrived: a channel still loading is waited for, not restarted. */
    private var lastLoad = now()
    private var lastBuffered = -1L

    private fun now() = android.os.SystemClock.elapsedRealtime()

    /** Opens [key] in the running player. */
    fun zap(key: String) {
        if (key.isBlank()) return
        current = key
        LeXiaLive.current = key
        attempt = 0
        rounds = 0
        retryAt = 0L
        note = ""
        cardUntil = now() + CARD_MS
        open(key, 0)
    }

    fun step(by: Int) {
        val at = LeXiaLive.indexOf(current)
        val list = LeXiaLive.items
        if (list.size < 2 || at < 0) return
        zap(list[((at + by) % list.size + list.size) % list.size].key)
    }

    private fun open(key: String, att: Int) {
        busy = true
        switchedAt = now()
        lastLoad = now()
        lastBuffered = -1L
        started = false
        scope.launch {
            val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { LeXiaLive.resolver?.invoke(key, att) }.getOrNull()
            }
            busy = false
            if (key != current) return@launch
            if (found == null) {
                if (att == 0 && rounds == 0) return@launch giveUp()
                // Every way tried once: start again from the first, after a pause that grows.
                attempt = 0
                rounds++
                if (rounds > MAX_ROUNDS) return@launch giveUp()
                retryAt = now() + rounds * 3_000L
                return@launch
            }
            switchedAt = now()
            vm.onEvent(
                com.nuvio.tv.ui.screens.player.PlayerEvent.OnSourceStreamSelected(
                    com.nuvio.tv.domain.model.Stream(
                        name = found.label, title = null, description = null, url = found.url,
                        ytId = null, infoHash = null, fileIdx = null, externalUrl = null,
                        behaviorHints = com.nuvio.tv.domain.model.StreamBehaviorHints(
                            notWebReady = null, bingeGroup = null, countryWhitelist = null,
                            proxyHeaders = com.nuvio.tv.domain.model.ProxyHeaders(found.headers.takeIf { it.isNotEmpty() }, null)
                        ),
                        addonName = found.label, addonLogo = null
                    )
                )
            )
        }
    }

    private fun giveUp() {
        note = "Bu kanal şu an açılmıyor"
        retryAt = 0L
        panel = LeXiaLive.indexOf(current).coerceAtLeast(0)
        panelTouched = now()
    }

    /** The next way to open the channel playing: a fresh link, or another source. */
    fun recover() {
        if (busy || current.isBlank()) return
        note = "Yeniden bağlanıyor…"
        attempt++
        open(current, attempt)
    }

    /** Called every half second while the player is open. */
    fun tick() {
        if (busy) return
        val t = now()
        if (retryAt > 0L) {
            if (t >= retryAt) {
                retryAt = 0L
                note = "Yeniden bağlanıyor…"
                open(current, 0)
            }
            return
        }
        val s = vm.uiState.value
        val exo = vm.exoPlayer
        val buffered = vm.playbackTimeline.value.bufferedPosition
        if (buffered != lastBuffered) {
            lastBuffered = buffered
            lastLoad = t
        }
        val playing = s.isPlaying && !s.showLoadingOverlay && !s.isBuffering && s.error == null
        if (playing) {
            lastGood = t
            if (!started) {
                started = true
                rounds = 0
                if (note == "Yeniden bağlanıyor…") note = ""
                LeXiaLive.onPlaying?.invoke(current)
                // Opened in place of another channel, the player may start where that one was: live is wanted.
                if (exo != null && exo.isCurrentMediaItemLive && exo.currentLiveOffset > BEHIND_MS / 3) exo.seekToDefaultPosition()
            } else if (exo != null && exo.isCurrentMediaItemLive && exo.currentLiveOffset > BEHIND_MS) {
                // Far behind live after long stalls: back to live.
                exo.seekToDefaultPosition()
            }
            return
        }
        // Paused on purpose: nothing to mend.
        if (exo != null && !exo.playWhenReady && s.error == null) {
            lastGood = t
            return
        }
        when {
            s.error != null -> recover()
            // Not playing yet: given time while nothing arrives, and a longer limit in all.
            !started && t - maxOf(switchedAt, lastLoad) > START_WAIT_MS -> recover()
            !started && t - switchedAt > START_LIMIT_MS -> recover()
            started && t - maxOf(lastGood, lastLoad) > STALL_MS -> recover()
        }
    }

    companion object {
        private const val CARD_MS = 5_000L
        /** A channel gets this long to show a picture before the next way is tried. */
        private const val START_WAIT_MS = 25_000L
        /** However it is loading, a channel that shows nothing after this long is reopened. */
        private const val START_LIMIT_MS = 45_000L
        /** Stalled this long while playing: reconnected. */
        private const val STALL_MS = 9_000L
        /** This far behind live: back to live. */
        private const val BEHIND_MS = 90_000L
        private const val MAX_ROUNDS = 5
    }
}

/** The channel's name and what is on, bottom left, for a few seconds after a change. */
@Composable
fun LeXiaLiveCard(control: LeXiaLiveController) {
    val now = androidx.compose.runtime.produceState(android.os.SystemClock.elapsedRealtime(), control.cardUntil) {
        while (true) {
            value = android.os.SystemClock.elapsedRealtime()
            kotlinx.coroutines.delay(250)
        }
    }
    val item = LeXiaLive.items.firstOrNull { it.key == control.current }
    val shown = now.value < control.cardUntil && control.panel < 0 && item != null
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(300), label = "card")
    Box(Modifier.fillMaxSize()) {
        if (alpha > 0f && item != null) Column(
            Modifier.align(Alignment.BottomStart).padding(start = 48.dp, bottom = 40.dp)
                .alpha(alpha)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xCC16171B))
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp))
                .padding(horizontal = 22.dp, vertical = 16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "CANLI",
                    style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp, color = Color.White),
                    modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(Color(0xFFFF3B30)).padding(horizontal = 7.dp, vertical = 2.dp)
                )
                Text(item.name, style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.85f)), modifier = Modifier.padding(start = 10.dp))
            }
            if (item.title.isNotBlank()) Text(
                item.title,
                style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp).width(460.dp)
            )
        }
        if (control.note.isNotBlank()) Text(
            control.note,
            style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White),
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 28.dp, end = 36.dp)
                .clip(RoundedCornerShape(18.dp)).background(Color(0xCC16171B)).padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}

