// LeXia: live TV in LeXia's player. Not Nuvio code.
package com.nuvio.tv

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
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
import coil3.request.allowHardware
import coil3.toBitmap
import coil3.request.crossfade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Live TV: the channels the player can move between, handed over by LeXia's Canlı TV page before
 * the player starts, in the page's categories. OK opens them on the left of the picture (a
 * category column and the channel list); CH+ / CH− and the number keys change the channel at
 * once. The player answers [LeXiaPlayerActivity.RESULT_LIVE_KEY] with the channel playing.
 */
object LeXiaLive {

    /** One channel: its number (0 when it has none), logo, and what is on now and next. */
    class Item(
        val key: String,
        val name: String,
        val number: Int,
        val logo: String,
        val title: String,
        /** "21:30'a kadar"; empty when unknown. */
        val until: String,
        val next: String,
        /** The programme's picture (a film's or series' backdrop); empty for news and the like. */
        val art: String,
        /** How far the programme on now has gone, 0–1; negative when unknown. */
        val progress: Float,
        /** What the programme is when known: "Dizi · 2019 · Dram". */
        val meta: String = "",
        /** The programme has a LeXia page (a film or series): ▶ on the card opens it. */
        val page: Boolean = false,
        /** The programme's picture, large (the opening screen and the list's glass). */
        val bigArt: String = ""
    )

    /** A category of the list: "Favoriler", "Tüm kanallar", "Spor"… */
    class Group(val name: String, val keys: List<String>)

    @Volatile private var index: Map<String, Item> = emptyMap()
    @Volatile var groups: List<Group> = emptyList()
        private set
    /** The channel playing; read by the player's own controls, which show it in place of a title. */
    var current: String by mutableStateOf("")
    /** True while the player plays live TV (its controls then show the channel, not a film). */
    var on: Boolean by mutableStateOf(false)
    /** The category the channel was chosen in. */
    @Volatile var group: String = ""
        private set

    /** Programme lines read while the list is open, newer than those handed over. */
    val fresh = mutableStateMapOf<String, Item>()
    /** Channels that would not open when last tried: the list shows them faded, "açılmadı". */
    val failed = mutableStateMapOf<String, Boolean>()
    /** The source the channel playing came from ("Abonelik" or an add-on's name), for [onPlaying]. */
    var playingFrom: String by mutableStateOf("")
    /**
     * Told when a channel would not open (every way tried). [lasting]: false when it may well be a
     * passing failure (a way that answered late, or no way gave an address at all).
     */
    @Volatile var onFailed: ((key: String, lasting: Boolean) -> Unit)? = null
    /** The way the player was started with (its [Candidate.at]): a retry goes on after it. */
    @Volatile var firstAttempt: Int = 0
    /** Opens the LeXia page of what is on [key] now (a film or series), over [host]. */
    @Volatile var openPage: ((host: android.app.Activity, key: String) -> Unit)? = null
    /** The player showing live TV, for what opens over it. */
    @Volatile var host: java.lang.ref.WeakReference<android.app.Activity>? = null
    /** Set before the player is built: this player is for live TV (read by [lexiaTsFlags]). */
    @Volatile var building: Boolean = false
    /**
     * Picture but no sound: the TV took the channel's Dolby sound and played nothing. Set by the
     * player: the sound is decoded here as plain stereo from now on (live TV only), and the player
     * is built again. False when it was already plain stereo (nothing left to try).
     */
    @Volatile var onSilent: (() -> Boolean)? = null
    /** The next channel change builds the player afresh (once), so new sound settings take hold. */
    @Volatile var rebuildOnce: Boolean = false
    /** Loud and quiet channels evened out (the player's night sound, while live TV plays). */
    @Volatile var evenSound: Boolean = true
    /** Where each channel's own picture fit and sound language are kept (set by the player). */
    @Volatile var looks: android.content.SharedPreferences? = null
    /** Gives the player a picture fit by its name (set by the player). */
    @Volatile var setAspect: ((String) -> Unit)? = null
    /** The fit live TV uses for a channel with none of its own (the owner's usual). */
    @Volatile var usualAspect: String = ""

    /** What a channel really sends, seen when it last played: "4K", "FHD · 50 fps"… */
    val quality = mutableStateMapOf<String, String>()
    /** Each channel's own colour, taken from its logo (0 when it has none to give). */
    val tone = mutableStateMapOf<String, Int>()

    fun qualityOf(key: String): String = quality[key] ?: looks?.getString("q:$key", null).orEmpty()

    fun toneOf(key: String): Int = tone[key] ?: looks?.getInt("c:$key", 0) ?: 0

    fun keepQuality(key: String, q: String) {
        if (q.isEmpty() || quality[key] == q) return
        quality[key] = q
        looks?.edit()?.putString("q:$key", q)?.apply()
    }

    fun keepTone(key: String, c: Int) {
        if (tone[key] == c) return
        tone[key] = c
        looks?.edit()?.putInt("c:$key", c)?.apply()
    }

    /** "4K", "FHD", "HD", "SD" from the picture's height; with the frame rate when it is high. */
    fun qualityText(height: Int, fps: Float): String {
        if (height <= 0) return ""
        val q = when {
            height >= 1800 -> "4K"
            height >= 1000 -> "FHD"
            height >= 700 -> "HD"
            else -> "SD"
        }
        return if (fps >= 47f) "$q · ${Math.round(fps)} fps" else q
    }

    /**
     * A logo's own colour: its most common strong hue (white, black and greys left out), made bright
     * enough to glow on a dark screen. 0 when the logo is plain.
     */
    fun toneFrom(b: android.graphics.Bitmap): Int {
        val small = try { android.graphics.Bitmap.createScaledBitmap(b, 24, 24, true) } catch (e: Exception) { return 0 }
        val weight = FloatArray(12)
        val sums = Array(12) { FloatArray(3) }
        val hsv = FloatArray(3)
        var seen = 0
        for (y in 0 until 24) for (x in 0 until 24) {
            val px = small.getPixel(x, y)
            if (android.graphics.Color.alpha(px) < 128) continue
            seen++
            android.graphics.Color.colorToHSV(px, hsv)
            if (hsv[1] < 0.35f || hsv[2] < 0.25f) continue
            val bin = ((hsv[0] / 30f).toInt()).coerceIn(0, 11)
            val w = hsv[1] * hsv[2]
            weight[bin] += w
            sums[bin][0] += hsv[0] * w
            sums[bin][1] += hsv[1] * w
            sums[bin][2] += hsv[2] * w
        }
        if (small !== b) small.recycle()
        val best = weight.indices.maxByOrNull { weight[it] } ?: return 0
        // A few coloured dots in a plain logo are not its colour.
        if (seen == 0 || weight[best] < seen * 0.06f) return 0
        val w = weight[best]
        return android.graphics.Color.HSVToColor(floatArrayOf(sums[best][0] / w, (sums[best][1] / w).coerceIn(0.55f, 0.9f), 0.92f))
    }

    /** Hands over every channel, the categories, the one to play and the category it is in. */
    fun set(items: List<Item>, groups: List<Group>, current: String, group: String) {
        index = items.associateBy { it.key }
        // The lists are keyed by group name and channel key: the same one twice would close the player.
        // Groups of one name become one; a channel is once in a group.
        val merged = LinkedHashMap<String, LinkedHashSet<String>>()
        groups.forEach { g -> merged.getOrPut(g.name) { LinkedHashSet() }.addAll(g.keys.filter { it in index }) }
        this.groups = merged.filterValues { it.isNotEmpty() }.map { (name, keys) -> Group(name, keys.toList()) }
        this.current = current
        this.group = group
        fresh.clear()
    }

    fun get(key: String): Item? = fresh[key] ?: index[key]

    /** The channel numbered [n]: in [preferred] first (two subscriptions can share numbers). */
    fun byNumber(n: Int, preferred: Group?): Item? {
        if (n <= 0) return null
        preferred?.keys?.forEach { k -> index[k]?.takeIf { it.number == n }?.let { return get(k) } }
        return index.values.firstOrNull { it.number == n }?.let { get(it.key) }
    }

    /** One way to open a channel: an address and the headers it wants; [at] is which way it is (0, 1…). */
    /**
     * A way to open a channel. [origin]: the streaming network it comes from
     * ([LeXiaFailover.origin]); two ways of one origin fail together.
     */
    class Candidate(
        val url: String, val headers: Map<String, String>, val label: String, val at: Int = -1,
        val origin: String = LeXiaFailover.origin(url)
    )

    /** What happens when no way opened a channel, before or after it showed a picture. */
    enum class NoWay { GIVE_UP, AGAIN_SOON, AGAIN_LATER }

    /**
     * No (more) way for the channel: one that never showed a picture is tried once more from the
     * first way (a passing error is not "closed"); one that played is mended patiently, a few
     * rounds with growing pauses.
     */
    fun afterNoWay(everPlayed: Boolean, rounds: Int, maxRounds: Int): NoWay = when {
        !everPlayed -> if (rounds >= 1) NoWay.GIVE_UP else NoWay.AGAIN_SOON
        rounds + 1 > maxRounds -> NoWay.GIVE_UP
        else -> NoWay.AGAIN_LATER
    }

    /** A failure is remembered only when some way gave an address and none was cut short for being late. */
    fun lastingFailure(gotAddress: Boolean, wasLate: Boolean): Boolean = gotAddress && !wasLate

    /** The next attempt after [found] was asked for as attempt [asked]: after the way it really is. */
    fun nextAttempt(asked: Int, found: Candidate): Int = maxOf(asked, found.at) + 1

    /**
     * LeXia's side, set before the player starts. [resolver] runs off the main thread and gives the
     * channel's [attempt]th way to open it (a fresh link each time), or null when there is none
     * that far; [onPlaying] is told when a channel really plays; [keepAlive] runs every minute while
     * watching (the subscription's session); [prefetch] gets a channel ready before it is chosen;
     * [refresh] reads what is on a channel again (off the main thread).
     */
    @Volatile var resolver: ((key: String, attempt: Int) -> Candidate?)? = null
    /**
     * Another way to [key] than the one playing, checked and ready (off the main thread): ways of
     * another streaming network first, none of [avoided]; null when there is none.
     */
    @Volatile var standby: ((key: String, playing: Candidate?, avoided: Set<String>) -> Candidate?)? = null
    /**
     * What happened to a way of a channel, for its source's record: "opened" (ms: how long it
     * took), "failed", "stopped" (stopped while playing), "rebuffer" (ms: the stall), "swap_ok",
     * "swap_fail".
     */
    @Volatile var report: ((key: String, way: Candidate?, event: String, ms: Long) -> Unit)? = null
    /** The TV has a network now (a fault with no network is nobody's). */
    @Volatile var netUp: (() -> Boolean)? = null
    /** The way the channel playing was opened with (set by LeXia for the first, then by the player). */
    @Volatile var playingWay: Candidate? = null
    @Volatile var onPlaying: ((String) -> Unit)? = null
    @Volatile var keepAlive: (() -> Unit)? = null
    @Volatile var prefetch: ((String) -> Unit)? = null
    /** Like [prefetch], for the channels either side of the one playing: never asks the subscription (one stream at a time). */
    @Volatile var prefetchNear: ((String) -> Unit)? = null
    @Volatile var refresh: ((String) -> Item?)? = null
    /**
     * Set by the player while live TV plays: a reminder (channel key, programme, channel name) is
     * shown as a card there; false when it could not be.
     */
    @Volatile var remind: ((key: String, title: String, channel: String) -> Boolean)? = null
    /** LeXia's TV guide, opened from the player (Rehber key, or ▶ in the channel list). */
    @Volatile var openGuide: (() -> Unit)? = null
    /** A channel chosen in the TV guide while the player is open: the player switches to it. */
    var zapRequest: String by mutableStateOf("")
}

/**
 * What keeps a live channel playing, stronger than a film's playback: a stall or an error never
 * ends it. The player is given a fresh link for the same channel (a subscription's links expire),
 * then the channel's other sources, round and round with growing pauses; only when every way
 * failed for a while does it say so and open the channel list. A channel left far behind live
 * goes back to live. Channels change in place, without closing the player.
 *
 * It also holds the channel list's state and answers the remote while live TV plays.
 */
@androidx.media3.common.util.UnstableApi
class LeXiaLiveController(
    private val vm: com.nuvio.tv.ui.screens.player.PlayerViewModel,
    private val scope: kotlinx.coroutines.CoroutineScope
) {
    /** The channel list on the left. */
    var open by mutableStateOf(false)
        private set
    /** In the list, the category column has the remote (◀ goes there). */
    var inCategories by mutableStateOf(false)
        private set
    /** The category shown in the list. */
    var cat by mutableStateOf(0)
        private set
    /** The chosen line of the list. */
    var row by mutableStateOf(0)
        private set
    /** The number being typed with the number keys. */
    var digits by mutableStateOf("")
        private set
    /** A short word at the top ("Yeniden bağlanıyor…"); empty when all is well. */
    var note by mutableStateOf("")
        private set
    /** A channel is on its way (no picture yet): the opening screen covers the player's own. */
    var opening by mutableStateOf(true)
        private set
    /** A reminder on screen: the channel, the programme and the channel's name. */
    var reminder by mutableStateOf<Triple<String, String, String>?>(null)
        private set
    private var reminderJob: Job? = null

    fun showReminder(key: String, title: String, channel: String) {
        reminder = Triple(key, title, channel)
        reminderJob?.cancel()
        reminderJob = scope.launch {
            delay(25_000)
            reminder = null
        }
    }

    /** The logo strip at the side shows until this time (elapsed ms): ▲ ▼ are moving through the channels. */
    var stripUntil by mutableStateOf(0L)
        private set
    /** The channels ▲ ▼ move through, in order. */
    val stepKeys: List<String> get() = LeXiaLive.groups.getOrNull(playingCat)?.keys.orEmpty()

    /** The channel ▲ ▼ are moving to, opened once the remote rests (empty when none). */
    var pending by mutableStateOf("")
        private set
    /** The channel the card shows: the one ▲ ▼ landed on, else the one playing. */
    val cardKey: String get() = pending.ifBlank { current }
    /** The card was asked for (▶, Info): it stays longer and shows the remote's keys. */
    var cardLong by mutableStateOf(false)
        private set
    /** The channel card shows until this time (elapsed ms). */
    var cardUntil by mutableStateOf(now() + CARD_MS)
        private set
    var current by mutableStateOf(LeXiaLive.current)
        private set
    /** The channel watched before this one ("Önceki kanal"). */
    var previous by mutableStateOf("")
        private set
    private var touched = now()
    /** The category CH+ / CH− move in. */
    private var playingCat = startCategory()

    private var attempt = LeXiaLive.firstAttempt.also { LeXiaLive.firstAttempt = 0 }
    private var rounds = 0
    /** Some way gave an address since the channel was chosen (else a failure may be a passing one). */
    private var gotAddress = true
    /** A way was passed over for answering late since the channel was chosen. */
    private var wasLate = false
    /** That late answer, still coming: used when no other way opens. */
    private var lateAsk: kotlinx.coroutines.Deferred<LeXiaLive.Candidate?>? = null
    private var lateKey = ""
    private var infoJob: Job? = null
    private var busy = false
    private var started = false
    private var switchedAt = now()
    private var lastGood = now()
    private var retryAt = 0L
    /** The last time more of the stream arrived: a channel still loading is waited for, not restarted. */
    private var lastLoad = now()
    private var lastBuffered = -1L
    private var digitJob: Job? = null
    private var prefetchJob: Job? = null
    private var noteJob: Job? = null
    private var stepJob: Job? = null
    private var neighbourJob: Job? = null
    /** The channel has shown a picture since it was chosen: a later stall is mended patiently. */
    private var everPlayed = false
    /** Every way was tried and none opened: nothing more is tried until another channel is chosen. */
    private var gaveUp = false
    /** When the channel playing was chosen: a channel that shows nothing for long is said to be closed. */
    private var chosenAt = now()
    /** Each opening's number: a late answer for an earlier one is dropped. */
    private var gen = 0
    /** OK went down while nothing was on screen, and was held: the options came instead of the list. */
    private var okDown = false
    private var okHeld = false
    /** Back went down while the card showed: the card goes, the player stays. */
    private var backEaten = false

    private fun now() = SystemClock.elapsedRealtime()

    /** The player's state: its controls showing hide the card. */
    val playerState get() = vm.uiState

    /** The opening screen is up (set by it, so the card and the note keep out of its way). */
    var coverShown by mutableStateOf(false)

    private fun startCategory(): Int {
        val g = LeXiaLive.groups
        val named = g.indexOfFirst { it.name == LeXiaLive.group && current in it.keys }
        if (named >= 0) return named
        return g.indexOfFirst { current in it.keys }.coerceAtLeast(0)
    }

    /** The lines of category [c]: "Önceki kanal" first when there is one, then its channels. */
    fun rows(c: Int = cat): List<String> {
        val keys = LeXiaLive.groups.getOrNull(c)?.keys.orEmpty()
        val prev = previous
        return if (prev.isNotBlank() && prev != current && LeXiaLive.get(prev) != null) listOf(PREVIOUS) + keys else keys
    }

    // ── The list ────────────────────────────────────────────────────────────────

    fun openList(categories: Boolean = false, group: String = "") {
        if (LeXiaLive.groups.isEmpty()) return
        val named = if (group.isEmpty()) -1 else LeXiaLive.groups.indexOfFirst { it.name == group }
        cat = if (named >= 0) named else playingCat.coerceIn(0, LeXiaLive.groups.lastIndex)
        row = rows().indexOf(current).coerceAtLeast(0)
        inCategories = categories
        touched = now()
        open = true
    }

    fun closeList() {
        open = false
        inCategories = false
    }

    private fun move(by: Int) {
        if (inCategories) {
            val last = LeXiaLive.groups.lastIndex
            if (last < 0) return
            cat = (cat + by).coerceIn(0, last)
            // The channels beside follow the category, landing on the one playing when it is there.
            row = rows().indexOf(current).coerceAtLeast(0)
            return
        }
        val list = rows()
        if (list.isEmpty()) return
        row = (row + by).coerceIn(0, list.lastIndex)
        // The chosen channel is made ready once the list rests on it, so OK opens it at once: only
        // add-on addresses (asking the subscription for another channel's link while one plays can
        // end the one playing on a one-screen subscription).
        val key = list[row].let { if (it == PREVIOUS) previous else it }
        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            delay(450)
            withContext(Dispatchers.IO) { runCatching { LeXiaLive.prefetchNear?.invoke(key) } }
        }
    }

    private fun choose() {
        val list = rows()
        val picked = list.getOrNull(row) ?: return closeList()
        closeList()
        if (picked == PREVIOUS) return zap(previous)
        playingCat = cat
        if (picked != current || gaveUp) zap(picked)
    }

    // ── Changing the channel ────────────────────────────────────────────────────

    /** Opens [key] in the running player. */
    fun zap(key: String) {
        // The same channel again after it would not open: tried afresh.
        if (key.isBlank() || (key == current && !gaveUp)) return
        if (current.isNotBlank() && current != key) previous = current
        current = key
        LeXiaLive.current = key
        attempt = 0
        rounds = 0
        gotAddress = false
        wasLate = false
        lateAsk = null
        lateKey = ""
        retryAt = 0L
        note = ""
        everPlayed = false
        gaveUp = false
        chosenAt = now()
        neighbourJob?.cancel()
        resetSwitching()
        cardUntil = now() + CARD_MS
        cardLong = false
        // The sound goes down softly rather than cutting off; it comes up with the new picture.
        fade(0f, 160L)
        open(key, 0)
        // The card shows what is on now, read afresh.
        scope.launch {
            val item = withContext(Dispatchers.IO) { runCatching { LeXiaLive.refresh?.invoke(key) }.getOrNull() }
            if (item != null) LeXiaLive.fresh[key] = item
        }
    }

    /**
     * ▲ ▼ and CH+ / CH−: the next channel of the category it was chosen in. The card shows it at
     * once; it opens when the remote rests, so a few quick presses walk past channels like a TV's.
     */
    fun step(by: Int) {
        val keys = LeXiaLive.groups.getOrNull(playingCat)?.keys.orEmpty()
        val at = keys.indexOf(cardKey).takeIf { it >= 0 } ?: keys.indexOf(current)
        if (keys.size < 2 || at < 0) return
        val target = keys[((at + by) % keys.size + keys.size) % keys.size]
        pending = target
        cardLong = false
        cardUntil = now() + CARD_MS
        stripUntil = now() + STRIP_MS
        // Nothing is asked of the subscription for channels only walked past (CH+ held): the link
        // comes when the remote rests, and what is on only for a channel it stops on a moment.
        stepJob?.cancel()
        stepJob = scope.launch {
            delay(STEP_REST_MS)
            pending = ""
            if (target != current) zap(target)
        }
        infoJob?.cancel()
        if (!LeXiaLive.fresh.containsKey(target)) infoJob = scope.launch {
            delay(INFO_REST_MS)
            val item = withContext(Dispatchers.IO) { runCatching { LeXiaLive.refresh?.invoke(target) }.getOrNull() }
            if (item != null) LeXiaLive.fresh[target] = item
        }
    }

    /** ▶ and Info: the channel card, longer, with the remote's keys under it. */
    fun showCard() {
        cardLong = true
        cardUntil = now() + CARD_LONG_MS
    }

    fun hideCard() {
        cardUntil = 0L
        cardLong = false
    }

    val cardShown: Boolean get() = now() < cardUntil

    /** The player's own controls (sound and subtitles, picture, the other player). */
    private fun options() {
        hideCard()
        if (!vm.uiState.value.showControls) vm.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnToggleControls)
    }

    private fun type(d: Int) {
        if (digits.length >= 4) digits = ""
        digits += d.toString()
        digitJob?.cancel()
        digitJob = scope.launch {
            delay(if (digits.length >= 4) 600 else 1_600)
            commitDigits()
        }
    }

    /** The channel the typed number names, if any. */
    fun typed(): LeXiaLive.Item? = digits.toIntOrNull()?.let { LeXiaLive.byNumber(it, LeXiaLive.groups.getOrNull(playingCat)) }

    private fun commitDigits() {
        val n = digits.toIntOrNull()
        val found = typed()
        digits = ""
        if (n == null) return
        if (found == null) return say("$n numaralı kanal yok")
        closeList()
        zap(found.key)
    }

    private fun say(text: String) {
        note = text
        noteJob?.cancel()
        noteJob = scope.launch {
            delay(3_000)
            if (note == text) note = ""
        }
    }

    // ── The remote ──────────────────────────────────────────────────────────────

    /**
     * Live TV's keys, before the player sees them. [controlsShown]: the player's own controls or
     * pause screen are up, and OK and the arrows are theirs. True when the key was used here.
     */
    fun onKey(event: KeyEvent, controlsShown: Boolean): Boolean {
        val k = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        val up = event.action == KeyEvent.ACTION_UP
        val digit = when (k) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> k - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> k - KeyEvent.KEYCODE_NUMPAD_0
            else -> -1
        }
        if (digit >= 0) {
            if (down && event.repeatCount == 0) type(digit)
            return true
        }
        if (open) {
            touched = now()
            when (k) {
                KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> return false
                KeyEvent.KEYCODE_DPAD_UP -> if (down) move(-1)
                KeyEvent.KEYCODE_DPAD_DOWN -> if (down) move(1)
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> if (down) move(-PAGE)
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> if (down) move(PAGE)
                KeyEvent.KEYCODE_DPAD_LEFT -> if (down) inCategories = true
                // ▶ from the channels: the TV guide (from the categories: back to the channels).
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) {
                    if (inCategories) inCategories = false
                    else if (event.repeatCount == 0 && LeXiaLive.openGuide != null) { closeList(); LeXiaLive.openGuide?.invoke() }
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    if (up) { if (inCategories) inCategories = false else choose() }
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> if (up) closeList()
                KeyEvent.KEYCODE_LAST_CHANNEL -> if (up && previous.isNotBlank()) { closeList(); zap(previous) }
            }
            return true
        }
        when (k) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> {
                // Held, it walks on through the channels, as a TV's does.
                if (down) step(if (k == KeyEvent.KEYCODE_CHANNEL_UP || k == KeyEvent.KEYCODE_PAGE_UP) 1 else -1)
                return true
            }
            KeyEvent.KEYCODE_LAST_CHANNEL -> {
                if (up && previous.isNotBlank()) zap(previous)
                return true
            }
            KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_PROG_RED -> {
                if (up) { if (LeXiaLive.openGuide != null) LeXiaLive.openGuide?.invoke() else openList() }
                return true
            }
            // The coloured keys, as on a TV box: green favourites, yellow recent, blue the categories.
            KeyEvent.KEYCODE_PROG_GREEN -> {
                if (up) openList(group = "Favoriler")
                return true
            }
            KeyEvent.KEYCODE_PROG_YELLOW -> {
                if (up) openList(group = "Son izlenenler")
                return true
            }
            KeyEvent.KEYCODE_PROG_BLUE -> {
                if (up) openList(categories = true)
                return true
            }
        }
        // A reminder on screen: OK goes to its channel, Back puts it away.
        reminder?.let { r ->
            if (k in OK_KEYS && !controlsShown) {
                if (up) {
                    reminder = null
                    LeXiaLive.get(r.first)?.let { zap(r.first) }
                }
                return true
            }
            if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) {
                if (up) reminder = null
                return true
            }
        }
        // OK held down: the options, and its letting go is not taken as a press.
        if (k in OK_KEYS && (okDown || okHeld)) {
            if (down && event.repeatCount > 0 && !okHeld) {
                okHeld = true
                options()
            }
            if (up) {
                if (!okHeld) openList()
                okDown = false
                okHeld = false
            }
            return true
        }
        if ((k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) && backEaten) {
            if (up) backEaten = false
            return true
        }
        if (controlsShown) return false
        when (k) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                // As a TV's remote and as CH+/CH−: ▲ the next channel (number up), ▼ the one before.
                if (down) step(if (k == KeyEvent.KEYCODE_DPAD_UP) 1 else -1)
                return true
            }
            in OK_KEYS -> {
                if (down && event.repeatCount == 0) okDown = true
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (up) openList(categories = true)
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_INFO -> {
                if (up) {
                    val item = LeXiaLive.get(cardKey)
                    val host = LeXiaLive.host?.get()
                    when {
                        // ▶ again on the card of a film or series: its LeXia page.
                        k == KeyEvent.KEYCODE_DPAD_RIGHT && cardShown && cardLong && item?.page == true && host != null -> {
                            hideCard()
                            LeXiaLive.openPage?.invoke(host, cardKey)
                        }
                        cardShown && cardLong -> hideCard()
                        else -> showCard()
                    }
                }
                return true
            }
            KeyEvent.KEYCODE_MENU -> {
                if (up) options()
                return true
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                // The card on screen goes first; the next Back leaves live TV.
                if (down && event.repeatCount == 0 && cardShown) {
                    backEaten = true
                    hideCard()
                    return true
                }
            }
        }
        return false
    }

    // ── Keeping it playing ──────────────────────────────────────────────────────

    private val sound = LiveSoundWatch()
    private var soundOn: androidx.media3.exoplayer.ExoPlayer? = null
    private var soundAt = 0L
    /** Once a session: the sound was found silent and mended (or nothing was left to try). */
    private var soundMended = false

    /** Picture but no sound, or sound that keeps breaking: plain stereo, and the channel again. */
    private fun checkSound(t: Long, exo: androidx.media3.exoplayer.ExoPlayer?) {
        if (exo !== soundOn) {
            runCatching { soundOn?.removeAnalyticsListener(sound) }
            sound.reset()
            soundOn = exo
            runCatching { exo?.addAnalyticsListener(sound) }
            soundAt = t
            return
        }
        val dt = (t - soundAt).coerceIn(0L, 1_000L)
        soundAt = t
        if (soundMended || !sound.poll(dt)) return
        soundMended = true
        if (LeXiaLive.onSilent?.invoke() != true) return
        LeXiaLive.rebuildOnce = true
        say(SOUND_FIX)
        open(current, attempt)
    }

    private fun open(key: String, att: Int) {
        sound.reset()
        watch.reset()
        busy = true
        switchedAt = now()
        lastLoad = now()
        lastBuffered = -1L
        started = false
        opening = true
        val mine = ++gen
        scope.launch {
            // A source that does not answer in time is passed over, not waited for. The asking runs
            // on its own: a portal stuck in a network call cannot hold the channel (TV, 7 Aralık:
            // "açılıyor…" stayed two minutes, the wait could not be cut short).
            var late = false
            val asking = scope.async(Dispatchers.IO) { runCatching { LeXiaLive.resolver?.invoke(key, att) }.getOrNull() }
            var found: LeXiaLive.Candidate? = kotlinx.coroutines.withTimeoutOrNull(RESOLVE_LIMIT_MS) { asking.await() }
                .also { if (it == null && !asking.isCompleted) late = true }
            if (mine != gen) return@launch
            busy = false
            if (key != current || gaveUp) return@launch
            if (found == null && late && att < MAX_ATTEMPTS) {
                // The next way is tried, and the late one is kept, not dropped: it may still come.
                wasLate = true
                lateAsk = asking
                lateKey = key
                attempt = att + 1
                return@launch open(key, attempt)
            }
            if (found == null) {
                // No other way: the late answer is waited for a while longer.
                val waiting = lateAsk?.takeIf { lateKey == key }
                lateAsk = null
                if (waiting != null) {
                    busy = true
                    found = kotlinx.coroutines.withTimeoutOrNull(LATE_WAIT_MS) { waiting.await() }
                    if (mine != gen) return@launch
                    busy = false
                    if (key != current || gaveUp) return@launch
                }
            }
            if (found == null) {
                when (LeXiaLive.afterNoWay(everPlayed, rounds, MAX_ROUNDS)) {
                    LeXiaLive.NoWay.GIVE_UP -> return@launch giveUp()
                    // Never showed a picture: once more from the first way, soon.
                    LeXiaLive.NoWay.AGAIN_SOON -> {
                        attempt = 0
                        rounds++
                        retryAt = now() + 1_500L
                    }
                    // Every way tried once: start again from the first, after a pause that grows.
                    LeXiaLive.NoWay.AGAIN_LATER -> {
                        attempt = 0
                        rounds++
                        retryAt = now() + rounds * 3_000L
                    }
                }
                return@launch
            }
            gotAddress = true
            // A retry goes on after this way (not to the same address again).
            attempt = LeXiaLive.nextAttempt(att, found) - 1
            play(found)
        }
    }

    /** The player is given [found] (in place: the player stays, the stream changes). */
    private fun play(found: LeXiaLive.Candidate) {
        switchedAt = now()
        way = found
        LeXiaLive.playingWay = found
        LeXiaLive.playingFrom = found.label
        run {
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

    // ── Another way, when the one playing stalls ────────────────────────────────

    /** What the player says of the stream (stalls, load errors), on the player playing now. */
    private val watch = LiveStreamWatch()
    private var watchOn: androidx.media3.exoplayer.ExoPlayer? = null
    private val guard = LeXiaFailover.Guard()
    /** The way playing (or being opened). */
    private var way: LeXiaLive.Candidate? = LeXiaLive.playingWay
    /** Another way to the channel, checked and ready, and when it was readied. */
    private var standbyWay: LeXiaLive.Candidate? = null
    private var standbyAt = 0L
    private var standbyAskedAt = 0L
    private var standbyJob: Job? = null
    /** Switched to another way, its first picture not yet there. */
    private var swapping = false
    /** That way failed: the next ready one is switched to at once (the last picture stays). */
    private var swapChain = false
    private var netAt = 0L
    private var netWas = true
    /**
     * The last picture of the way left, shown where the player's picture was until the new way's
     * first frame: the player clears its picture when its stream changes.
     */
    var frozen by mutableStateOf<LeXiaFailover.Frame?>(null)
        private set
    private var frozenUntil = 0L

    /** The stream watch follows the player (it is built again at times). */
    private fun followPlayer(t: Long) {
        val exo = vm.exoPlayer
        if (exo !== watchOn) {
            runCatching { watchOn?.removeAnalyticsListener(watch) }
            watch.reset()
            watchOn = exo
            runCatching { exo?.addAnalyticsListener(watch) }
        }
        // Each stall that ended goes to the source's record (the shortest are no stalls).
        for (ms in watch.takeEnded()) if (ms >= 500L) LeXiaLive.report?.invoke(current, way, "rebuffer", ms)
        if (frozen != null && t > frozenUntil) frozen = null
    }

    /** The TV has a network (asked at most every two seconds). */
    private fun netUp(t: Long): Boolean {
        if (t - netAt > 2_000L) {
            netAt = t
            netWas = runCatching { LeXiaLive.netUp?.invoke() }.getOrNull() ?: true
        }
        return netWas
    }

    private fun readyStandby(t: Long): LeXiaLive.Candidate? = standbyWay?.takeIf {
        t - standbyAt < if (it.label == "Abonelik") STANDBY_PORTAL_MS else STANDBY_MS
    }

    /** Another way to the channel is found and checked, off the main thread (once at a time). */
    private fun prepareStandby(t: Long, force: Boolean = false) {
        if (standbyJob?.isActive == true) return
        if (!force && (readyStandby(t) != null || t - standbyAskedAt < STANDBY_EVERY_MS)) return
        val ask = LeXiaLive.standby ?: return
        standbyAskedAt = t
        val key = current
        val playing = way
        val avoided = guard.avoided(t)
        standbyJob = scope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { ask(key, playing, avoided) }.getOrNull() }
            if (key != current) return@launch
            standbyWay = found
            standbyAt = now()
        }
    }

    /**
     * The player is switched to [next]: the last picture is copied first and stays on screen, the
     * sound eases out; the same player opens the other way (no second player).
     */
    private fun swap(next: LeXiaLive.Candidate, t: Long) {
        guard.switched(t, way?.origin.orEmpty())
        if (!swapChain) LeXiaLive.report?.invoke(current, way, "stopped", 0L)
        standbyWay = null
        swapping = true
        swapChain = false
        note = SWAPPING
        fade(0f, 200L)
        val key = current
        val mine = ++gen
        busy = true
        var went = false
        val go: (LeXiaFailover.Frame?) -> Unit = go@{ f ->
            if (went) return@go
            went = true
            if (mine != gen || key != current) return@go
            if (f != null || frozen == null) frozen = f
            frozenUntil = now() + SWAP_TRIAL_MS + CHAIN_WAIT_MS
            busy = false
            sound.reset()
            watch.reset()
            started = false
            opening = false
            lastLoad = now()
            lastBuffered = -1L
            attempt = LeXiaLive.nextAttempt(attempt, next) - 1
            play(next)
        }
        // A frame already on screen (a chain of switches) is kept; else the picture now.
        if (frozen != null) go(frozen)
        else {
            LeXiaFailover.grab(LeXiaLive.host?.get()?.window?.decorView, go)
            scope.launch {
                delay(400L)
                go(null)
            }
        }
    }

    /** The way switched to did not show a picture in time: the next ready way, else the usual mending. */
    private fun switchFailed(t: Long) {
        LeXiaLive.report?.invoke(current, way, "swap_fail", 0L)
        guard.leave(t, way?.origin.orEmpty())
        swapping = false
        swapChain = true
        standbyWay = null
        frozenUntil = t + CHAIN_WAIT_MS
        prepareStandby(t, force = true)
    }

    /** The way switched to plays: the copy goes, its source is noted. */
    private fun switchedOk() {
        LeXiaLive.report?.invoke(current, way, "swap_ok", 0L)
        swapping = false
        swapChain = false
        frozen = null
        way?.label?.takeIf { it.isNotBlank() }?.let { say("Yedek kaynak  ·  $it") }
    }

    /** Another channel: nothing of the last one's switching is kept. */
    private fun resetSwitching() {
        standbyJob?.cancel()
        standbyJob = null
        standbyWay = null
        standbyAskedAt = 0L
        swapping = false
        swapChain = false
        frozen = null
        guard.reset()
    }

    private var fadeJob: Job? = null

    /** The player's sound eased to [to] (0–1) over [ms]. */
    private fun fade(to: Float, ms: Long) {
        val exo = vm.exoPlayer ?: return
        fadeJob?.cancel()
        fadeJob = scope.launch {
            val from = runCatching { exo.volume }.getOrDefault(1f)
            val steps = 10
            for (i in 1..steps) {
                runCatching { exo.volume = from + (to - from) * i / steps }
                delay(ms / steps)
            }
        }
    }

    private fun giveUp() {
        fade(1f, 1L)
        if (current.isNotBlank()) {
            LeXiaLive.failed[current] = true
            LeXiaLive.onFailed?.invoke(current, LeXiaLive.lastingFailure(gotAddress, wasLate))
        }
        gaveUp = true
        busy = false
        gen++
        note = GAVE_UP
        retryAt = 0L
        opening = true
        openList()
    }

    /** The next way to open the channel playing: a fresh link, or another source. */
    fun recover() {
        if (busy || current.isBlank()) return
        // The way playing stopped (or never opened): its source's record says so.
        LeXiaLive.report?.invoke(current, way, if (started) "stopped" else "failed", 0L)
        note = if (everPlayed) RECONNECTING else TRYING
        attempt++
        open(current, attempt)
    }

    /**
     * The channels either side of the one playing get their links ready, so ▲ ▼ open them at once;
     * again every minute while it plays (a subscription's links are short-lived).
     */
    private fun neighbours() {
        neighbourJob?.cancel()
        neighbourJob = scope.launch {
            delay(1_500)
            while (true) {
                val keys = LeXiaLive.groups.getOrNull(playingCat)?.keys.orEmpty()
                val at = keys.indexOf(current)
                if (keys.size > 1 && at >= 0) {
                    val near = listOf(keys[(at + 1) % keys.size], keys[(at - 1 + keys.size) % keys.size]).distinct()
                    withContext(Dispatchers.IO) { near.forEach { k -> runCatching { LeXiaLive.prefetchNear?.invoke(k) } } }
                }
                delay(60_000)
            }
        }
    }

    // ── Each channel's own picture fit and sound language ───────────────────────

    private var looksKey = ""
    private var looksAt = 0L
    private var aspectSeen = ""
    private var audioSeen = ""
    private var audioDone = false

    /** The channel just started: its own fit (or the usual one), and its language once tracks are known. */
    private fun looksFor(key: String) {
        val store = LeXiaLive.looks ?: return
        looksKey = key
        looksAt = now()
        audioDone = false
        audioSeen = ""
        val want = store.getString("aspect:$key", null) ?: LeXiaLive.usualAspect
        val has = vm.uiState.value.aspectMode.name
        if (want.isNotBlank() && want != has) LeXiaLive.setAspect?.invoke(want)
        aspectSeen = want.ifBlank { has }
    }

    /** While a channel plays: the language it wants is chosen; a fit or language the owner picks is kept for it. */
    private fun keepLooks(t: Long) {
        val store = LeXiaLive.looks ?: return
        if (looksKey != current) return
        val s = vm.uiState.value
        // A fit chosen by the owner (not the one just given): this channel's from now on.
        val fit = s.aspectMode.name
        if (fit != aspectSeen && t - looksAt > 2_000L) {
            aspectSeen = fit
            store.edit().putString("aspect:$current", fit).apply()
        }
        val tracks = s.audioTracks
        if (tracks.size < 2) return
        val chosen = tracks.firstOrNull { it.index == s.selectedAudioTrackIndex } ?: tracks.firstOrNull { it.isSelected }
        val lang = chosen?.let { (it.language ?: it.name).trim() }.orEmpty()
        if (!audioDone) {
            audioDone = true
            looksAt = t
            val want = store.getString("audio:$current", null)
            if (want != null && want != lang) {
                val pick = tracks.firstOrNull { (it.language ?: it.name).trim() == want }
                if (pick != null) {
                    vm.onEvent(com.nuvio.tv.ui.screens.player.PlayerEvent.OnSelectAudioTrack(pick.index))
                    audioSeen = want
                    return
                }
            }
            audioSeen = lang
            return
        }
        if (lang.isNotEmpty() && lang != audioSeen && t - looksAt > 2_000L) {
            audioSeen = lang
            store.edit().putString("audio:$current", lang).apply()
        }
    }

    /** Called four times a second while the player is open. */
    fun tick() {
        val t = now()
        followPlayer(t)
        // The list closes by itself when left alone.
        if (open && t - touched > LIST_IDLE_MS && !gaveUp) closeList()
        // A picture that came after all: the channel plays (the code below takes it as started).
        val st = vm.uiState.value
        val showing = st.isPlaying && !st.showLoadingOverlay && !st.isBuffering && st.error == null
        if (gaveUp && !showing) return
        if (gaveUp) {
            gaveUp = false
            note = ""
        }
        // However the ways go, a channel that never showed a picture is said to be closed in time.
        if (!showing && !everPlayed && t - chosenAt > GIVE_UP_MS) {
            giveUp()
            return
        }
        if (busy) return
        if (retryAt > 0L) {
            if (t >= retryAt) {
                retryAt = 0L
                note = RECONNECTING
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
            checkSound(t, exo)
            if (started) {
                keepLooks(t)
                // Stalls that keep coming, or load errors: the other way is made ready meanwhile.
                if (everPlayed && !swapping && LeXiaFailover.signal(t, 0L, watch.rebufferTimes(), watch.errorTimes(), true) != LeXiaFailover.Signal.FINE && netUp(t)) prepareStandby(t)
                // What the channel really sends, once it has settled.
                if (exo != null && t - switchedAt > 3_000L) {
                    val f = runCatching { exo.videoFormat }.getOrNull()
                    if (f != null && f.height > 0) LeXiaLive.keepQuality(current, LeXiaLive.qualityText(minOf(f.width, f.height).takeIf { it > 0 } ?: f.height, f.frameRate))
                }
            }
            if (!started) {
                started = true
                everPlayed = true
                neighbours()
                // The picture is there: the opening screen goes and the card stays a moment.
                if (opening) cardUntil = maxOf(cardUntil, now() + CARD_MS)
                opening = false
                rounds = 0
                if (note == RECONNECTING || note == TRYING || note == GAVE_UP || note == SWAPPING) note = ""
                fade(1f, 550L)
                LeXiaLive.report?.invoke(current, way, "opened", t - switchedAt)
                if (swapping || swapChain) switchedOk()
                LeXiaLive.failed.remove(current)
                LeXiaLive.onPlaying?.invoke(current)
                looksFor(current)
                // Opened in place of another channel, the player may start where that one was: live is wanted.
                if (exo != null && exo.isCurrentMediaItemLive && exo.currentLiveOffset > BEHIND_MS / 3) exo.seekToDefaultPosition()
            } else if (exo != null && exo.isCurrentMediaItemLive && exo.currentLiveOffset > BEHIND_MS) {
                // Far behind live after long stalls: back to live.
                exo.seekToDefaultPosition()
            }
            return
        }
        // Paused on purpose: nothing to mend. (Before the first picture the player itself holds
        // playback back, which is not a pause: TV, 7 Aralık, a channel waited two minutes so.)
        if (started && exo != null && !exo.playWhenReady && s.error == null) {
            lastGood = t
            return
        }
        // A way switched to: its first picture is waited for a short while, no longer.
        if (swapping && !started) {
            if (s.error != null || t - switchedAt > SWAP_TRIAL_MS) switchFailed(t)
            return
        }
        if (swapChain) {
            val next = readyStandby(t)
            if (next != null && guard.allowChain(t)) return swap(next, t)
            if (standbyJob?.isActive != true || t > frozenUntil) {
                // No other way after all: the usual mending, from the way after this one.
                swapChain = false
                frozen = null
                note = RECONNECTING
                recover()
            }
            return
        }
        // The channel had played and stalls: the other way, when ready, takes over before the
        // usual mending would (a short dip is left alone; nothing is switched with no network).
        if (started && everPlayed) {
            val sig = if (s.error != null) LeXiaFailover.Signal.SWITCH
            else LeXiaFailover.signal(t, t - lastGood, watch.rebufferTimes(), watch.errorTimes(), netUp(t))
            if (sig != LeXiaFailover.Signal.FINE) prepareStandby(t)
            if (sig == LeXiaFailover.Signal.SWITCH && netUp(t) && guard.allow(t)) {
                val next = readyStandby(t)
                if (next != null) return swap(next, t)
            }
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
        /** The "Önceki kanal" line of the list. */
        const val PREVIOUS = "\u0001previous"
        private const val SOUND_FIX = "Ses düzeltiliyor…"
        const val SWAPPING = "Yedek kaynağa geçiliyor…"
        /** A way switched to has this long to show its first picture. */
        private const val SWAP_TRIAL_MS = 7_000L
        /** After a switched-to way failed, the next one is waited for this long (the last picture stays). */
        private const val CHAIN_WAIT_MS = 6_000L
        /** A ready way of the subscription is good this long (its links are short-lived); an add-on's longer. */
        private const val STANDBY_PORTAL_MS = 15_000L
        private const val STANDBY_MS = 60_000L
        /** A way is not made ready again sooner than this. */
        private const val STANDBY_EVERY_MS = 20_000L
        private const val RECONNECTING = "Yeniden bağlanıyor…"
        private const val TRYING = "Başka kaynak deneniyor…"
        const val GAVE_UP = "Bu kanal şu an açılmıyor"
        /** A source's link that takes longer than this is passed over. */
        private const val RESOLVE_LIMIT_MS = 8_000L
        /** With no other way, a late answer is waited for this much longer (within [GIVE_UP_MS]). */
        private const val LATE_WAIT_MS = 20_000L
        /** What is on a channel walked past with ▲ ▼ is read only when the remote rests this long. */
        private const val INFO_REST_MS = 250L
        private const val MAX_ATTEMPTS = 12
        private const val CARD_MS = 4_000L
        private const val CARD_LONG_MS = 8_000L
        /** The logo strip stays this long after the last ▲ ▼. */
        private const val STRIP_MS = 1_600L
        /** ▲ ▼ wait this long for the next press before the channel opens. */
        private const val STEP_REST_MS = 300L
        private val OK_KEYS = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
        private const val LIST_IDLE_MS = 8_000L
        private const val PAGE = 8
        /** A channel gets this long to show a picture before the next way is tried. */
        private const val START_WAIT_MS = 10_000L
        /** However it is loading, a channel that shows nothing after this long is reopened. */
        private const val START_LIMIT_MS = 20_000L
        /** A chosen channel that has shown nothing for this long is said to be closed. */
        private const val GIVE_UP_MS = 30_000L
        /** Stalled this long while playing: reconnected. */
        private const val STALL_MS = 9_000L
        /** This far behind live: back to live. */
        private const val BEHIND_MS = 90_000L
        private const val MAX_ROUNDS = 5
    }
}

// ── The look ───────────────────────────────────────────────────────────────────

private val Ink = Color(0xFF111216)
private val InkSoft = Color(0xFF55575E)
private val Glass = Color(0xD916171C)
private val LiveRed = Color(0xFFFF3B30)
private val GuideLoads = Dispatchers.IO.limitedParallelism(4)

/** Everything live TV draws over the picture: the channel card, the typed number, the note and the list. */
@androidx.media3.common.util.UnstableApi
@Composable
fun LeXiaLiveLayer(control: LeXiaLiveController) {
    Box(Modifier.fillMaxSize()) {
        Opening(control)
        LiveList(control)
        ChannelCard(control)
        LogoStrip(control)
        TypedNumber(control)
        ReminderCard(control)
        if (control.note.isNotBlank() && !control.coverShown) Text(
            control.note,
            style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 28.dp)
                .clip(RoundedCornerShape(20.dp)).background(Glass)
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(20.dp))
                .padding(horizontal = 18.dp, vertical = 8.dp)
        )
    }
}

/** Reads what is on [key] once it shows in the list. */
@Composable
private fun Fresh(key: String) {
    LaunchedEffect(key) {
        if (LeXiaLive.fresh.containsKey(key)) return@LaunchedEffect
        val item = withContext(GuideLoads) { runCatching { LeXiaLive.refresh?.invoke(key) }.getOrNull() }
        if (item != null) LeXiaLive.fresh[key] = item
    }
}

@Composable
private fun minuteClock(): String {
    val v = produceState(clockText()) {
        while (true) {
            delay(10_000)
            value = clockText()
        }
    }
    return v.value
}

private fun clockText(): String =
    java.text.SimpleDateFormat("HH:mm", java.util.Locale("tr", "TR")).format(java.util.Date())

@androidx.media3.common.util.UnstableApi
@Composable
private fun LiveList(c: LeXiaLiveController) {
    val shown by animateFloatAsState(if (c.open) 1f else 0f, tween(if (c.open) 240 else 200), label = "list")
    if (shown <= 0.001f) return
    val groups = LeXiaLive.groups
    val group = groups.getOrNull(c.cat) ?: return
    val rows = c.rows()
    Box(Modifier.fillMaxSize().alpha(shown)) {
        // Frosted glass: the chosen channel's programme picture shows through the dark (Apple TV).
        val pickedKey = rows.getOrNull(c.row)?.let { if (it == LeXiaLiveController.PREVIOUS) c.previous else it }
        val glassArt = pickedKey?.let { LeXiaLive.get(it) }?.let { it.bigArt.ifBlank { it.art } }.orEmpty()
        androidx.compose.animation.Crossfade(glassArt, animationSpec = tween(450), label = "glass") { art ->
            if (art.isNotBlank()) AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(art).crossfade(true).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxHeight().width(820.dp).alpha(0.38f)
            )
        }
        // The left half darkens softly; the picture stays clear on the right.
        Box(
            Modifier.fillMaxHeight().width(820.dp).background(
                Brush.horizontalGradient(
                    0f to Color(0xF5050507),
                    0.5f to Color(0xE0050507),
                    0.78f to Color(0x80050507),
                    1f to Color.Transparent
                )
            )
        )
        Row(
            Modifier.fillMaxHeight()
                .offset(x = (-36 * (1f - shown)).dp)
                .padding(start = 40.dp, top = 30.dp, bottom = 24.dp)
        ) {
            Categories(c, groups, Modifier.width(178.dp).fillMaxHeight())
            Spacer(Modifier.width(20.dp))
            Column(Modifier.width(430.dp).fillMaxHeight()) {
                Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        group.name,
                        style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Text(
                        "${group.keys.size} kanal",
                        style = TextStyle(fontSize = 13.sp, color = Color.White.copy(alpha = 0.45f)),
                        modifier = Modifier.padding(start = 12.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    Text(minuteClock(), style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.8f)))
                }
                val state = rememberLazyListState(initialFirstVisibleItemIndex = (c.row - 3).coerceAtLeast(0))
                FollowRow(state, c.row, c.cat)
                LazyColumn(
                    state = state,
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    itemsIndexed(rows, key = { i, k -> "$i|$k" }) { i, k ->
                        val chosen = i == c.row && !c.inCategories
                        if (k == LeXiaLiveController.PREVIOUS) PreviousRow(c.previous, chosen)
                        else ChannelRow(k, chosen, k == c.current)
                    }
                }
                val picked = rows.getOrNull(c.row)?.let { if (it == LeXiaLiveController.PREVIOUS) c.previous else it }
                if (picked != null) Info(picked)
            }
        }
    }
}

/** Keeps the chosen line in view, a few lines from the top, scrolling smoothly. */
@Composable
private fun FollowRow(state: LazyListState, row: Int, cat: Int) {
    LaunchedEffect(cat) { state.scrollToItem((row - 3).coerceAtLeast(0)) }
    LaunchedEffect(row) {
        val first = state.firstVisibleItemIndex
        val seen = state.layoutInfo.visibleItemsInfo.size.coerceAtLeast(6)
        if (row < first + 2 || row > first + seen - 3) state.animateScrollToItem((row - 3).coerceAtLeast(0))
    }
}

@androidx.media3.common.util.UnstableApi
@Composable
private fun Categories(c: LeXiaLiveController, groups: List<LeXiaLive.Group>, modifier: Modifier) {
    val dim by animateFloatAsState(if (c.inCategories) 1f else 0.62f, tween(180), label = "cats")
    Column(modifier.alpha(dim)) {
        Text(
            "KATEGORİLER",
            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = Color.White.copy(alpha = 0.45f)),
            modifier = Modifier.height(34.dp).padding(start = 14.dp, top = 11.dp)
        )
        val state = rememberLazyListState(initialFirstVisibleItemIndex = (c.cat - 3).coerceAtLeast(0))
        LaunchedEffect(c.cat) {
            val first = state.firstVisibleItemIndex
            val seen = state.layoutInfo.visibleItemsInfo.size.coerceAtLeast(6)
            if (c.cat < first + 1 || c.cat > first + seen - 2) state.animateScrollToItem((c.cat - 3).coerceAtLeast(0))
        }
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(groups, key = { i, g -> "$i|${g.name}" }) { i, g ->
                val focused = c.inCategories && i == c.cat
                val active = i == c.cat
                val shape = RoundedCornerShape(10.dp)
                Row(
                    Modifier.fillMaxWidth().height(38.dp).clip(shape)
                        .background(if (focused) Color.White else Color.Transparent)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (active && !focused) Box(Modifier.padding(end = 9.dp).size(width = 3.dp, height = 16.dp).clip(RoundedCornerShape(2.dp)).background(Color.White))
                    Text(
                        g.name,
                        style = TextStyle(
                            fontSize = 14.5.sp,
                            fontWeight = if (active || focused) FontWeight.SemiBold else FontWeight.Medium,
                            color = when {
                                focused -> Ink
                                active -> Color.White
                                else -> Color.White.copy(alpha = 0.6f)
                            }
                        ),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun Logo(item: LeXiaLive.Item?, chosen: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier.clip(shape).background(if (chosen) Color(0x14000000) else Color.White.copy(alpha = 0.07f)),
        contentAlignment = Alignment.Center
    ) {
        val logo = item?.logo.orEmpty()
        if (logo.isNotBlank()) AsyncImage(
            model = ImageRequest.Builder(LocalContext.current).data(logo).crossfade(true).allowHardware(false).build(),
            contentDescription = item?.name,
            contentScale = ContentScale.Fit,
            onSuccess = { st -> item?.key?.let { k -> learnTone(k) { st.result.image.toBitmap() } } },
            modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 4.dp)
        ) else Text(
            initials(item?.name.orEmpty()),
            style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (chosen) Ink else Color.White.copy(alpha = 0.8f))
        )
    }
}

/** Logos already looked at for their colour this time (a plain one gives none, and is not asked again). */
private val toneTried = java.util.Collections.synchronizedSet(HashSet<String>())

/** The channel's colour from its logo, once. */
private fun learnTone(key: String, bitmap: () -> android.graphics.Bitmap) {
    if (LeXiaLive.toneOf(key) != 0 || !toneTried.add(key)) return
    val c = runCatching { LeXiaLive.toneFrom(bitmap()) }.getOrDefault(0)
    if (c != 0) LeXiaLive.keepTone(key, c)
}

/** A small chip with what the channel really sends ("FHD"). */
@Composable
private fun QualityChip(text: String, dark: Boolean, modifier: Modifier = Modifier) {
    Text(
        text,
        style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp, color = if (dark) InkSoft else Color.White.copy(alpha = 0.8f)),
        maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(5.dp))
            .border(1.dp, if (dark) Color(0x33000000) else Color.White.copy(alpha = 0.3f), RoundedCornerShape(5.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp)
    )
}

private fun initials(name: String): String =
    name.split(' ', '-', '.').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase()

@Composable
private fun Plate(chosen: Boolean, tone: Int = 0, content: @Composable () -> Unit) {
    val grow by animateFloatAsState(if (chosen) 1.035f else 1f, tween(150), label = "row")
    val shape = RoundedCornerShape(11.dp)
    // The chosen line glows softly in its channel's colour.
    val glow = if (tone != 0) Color(tone) else Color.Black
    Box(
        Modifier.fillMaxWidth().height(46.dp).scale(grow)
            .then(if (chosen) Modifier.shadow(if (tone != 0) 18.dp else 14.dp, shape, ambientColor = glow, spotColor = glow) else Modifier)
            .clip(shape)
            .background(if (chosen) Color.White else Color.Transparent)
    ) { content() }
}

@Composable
private fun ChannelRow(key: String, chosen: Boolean, playing: Boolean) {
    Fresh(key)
    val item = LeXiaLive.get(key) ?: return
    // Would not open when last tried: faded, "açılmadı" in place of what is on (still OK to try).
    val dead = LeXiaLive.failed[key] == true && !playing
    val quality = LeXiaLive.qualityOf(key)
    Plate(chosen, LeXiaLive.toneOf(key)) {
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp).alpha(if (dead && !chosen) 0.45f else 1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (item.number > 0) "${item.number}" else "",
                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (chosen) InkSoft else Color.White.copy(alpha = 0.45f), textAlign = TextAlign.End),
                maxLines = 1,
                modifier = Modifier.width(36.dp)
            )
            Logo(item, chosen, Modifier.padding(start = 10.dp).size(width = 58.dp, height = 33.dp))
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (playing) Box(Modifier.padding(end = 7.dp).size(7.dp).clip(CircleShape).background(LiveRed))
                    Text(
                        item.name,
                        style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (chosen) Ink else Color.White),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (quality.isNotEmpty()) QualityChip(quality.substringBefore(" ·"), chosen, Modifier.padding(start = 7.dp))
                }
                if (dead) Text(
                    "Son denemede açılmadı",
                    style = TextStyle(fontSize = 11.5.sp, color = if (chosen) InkSoft else Color.White.copy(alpha = 0.55f)),
                    maxLines = 1
                ) else if (item.title.isNotBlank()) Text(
                    item.title,
                    style = TextStyle(fontSize = 11.5.sp, color = if (chosen) InkSoft else Color.White.copy(alpha = 0.55f)),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (!dead && item.progress >= 0f) Progress(item.progress, chosen, Modifier.padding(top = 3.dp).fillMaxWidth(0.62f))
            }
        }
    }
}

@Composable
private fun PreviousRow(key: String, chosen: Boolean) {
    val item = LeXiaLive.get(key) ?: return
    Plate(chosen) {
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "↩",
                style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (chosen) InkSoft else Color.White.copy(alpha = 0.55f), textAlign = TextAlign.End),
                modifier = Modifier.width(36.dp)
            )
            Logo(item, chosen, Modifier.padding(start = 10.dp).size(width = 58.dp, height = 33.dp))
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(
                    "Önceki kanal",
                    style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (chosen) Ink else Color.White),
                    maxLines = 1
                )
                Text(
                    item.name,
                    style = TextStyle(fontSize = 11.5.sp, color = if (chosen) InkSoft else Color.White.copy(alpha = 0.55f)),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun Progress(value: Float, dark: Boolean, modifier: Modifier) {
    Box(modifier.height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(if (dark) Color(0x26000000) else Color.White.copy(alpha = 0.2f))) {
        Box(Modifier.fillMaxWidth(value.coerceIn(0.03f, 1f)).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(if (dark) Ink else Color.White))
    }
}

/** Under the list: the chosen channel's programme, with its picture when it is a film or series. */
@Composable
private fun Info(key: String) {
    val item = LeXiaLive.get(key) ?: return
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().height(96.dp).padding(top = 10.dp, start = 8.dp, end = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(width = 124.dp, height = 70.dp).clip(shape)
                .background(Brush.linearGradient(listOf(Color(0xFF2A2C34), Color(0xFF141519)))),
            contentAlignment = Alignment.Center
        ) {
            if (item.art.isNotBlank()) AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(item.art).crossfade(true).build(),
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            ) else if (item.logo.isNotBlank()) AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(item.logo).crossfade(true).build(),
                contentDescription = item.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 14.dp)
            ) else Text(initials(item.name), style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.8f)))
        }
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            Text(
                item.title.ifBlank { item.name },
                style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White),
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                if (item.title.isBlank()) "Program bilgisi yok" else listOf(item.until, item.name).filter { it.isNotBlank() }.joinToString("  ·  "),
                style = TextStyle(fontSize = 12.5.sp, color = Color.White.copy(alpha = 0.6f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp)
            )
            if (item.next.isNotBlank()) Text(
                "Sonra: ${item.next}",
                style = TextStyle(fontSize = 12.5.sp, color = Color.White.copy(alpha = 0.42f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/**
 * While a channel opens, in place of the player's own loading screen (a turning circle and
 * "Canlı TV"): the channel's logo large in the middle, its number and name, what is on, and
 * "açılıyor…" with a thin moving line, as a TV shows it. ▲ ▼ show the channel they land on.
 */
@androidx.media3.common.util.UnstableApi
@Composable
private fun Opening(c: LeXiaLiveController) {
    val ui by c.playerState.collectAsState()
    // Also under the list and over the player's own error screen: live TV never shows those.
    // The picture is there: the cover goes at once, not at the controller's next look.
    val showing = ui.isPlaying && !ui.showLoadingOverlay && !ui.isBuffering && ui.error == null && c.note != LeXiaLiveController.GAVE_UP
    // A radio station has no picture: its face (logo, name) stays while it plays.
    val radio = c.cardKey.startsWith(RADIO_KEY)
    // Switching to another way of the same channel: the last picture stays, not the opening screen.
    val frame = c.frozen
    if (frame != null && !showing) {
        androidx.compose.runtime.SideEffect { c.coverShown = true }
        FrozenFrame(frame, c.note)
        return
    }
    val want = (c.opening && !showing) || ui.showLoadingOverlay || ui.error != null || radio
    androidx.compose.runtime.SideEffect { c.coverShown = want }
    val alpha by animateFloatAsState(if (want) 1f else 0f, tween(if (want) 120 else 220), label = "opening")
    if (alpha <= 0.001f) return
    val item = LeXiaLive.get(c.cardKey) ?: return
    val shape = RoundedCornerShape(26.dp)
    // The programme on now behind it, darkened, as a cinema's curtain (none for news and the like).
    val art = item.bigArt.ifBlank { item.art }
    Box(
        Modifier.fillMaxSize().alpha(alpha).background(Color(0xFF07080A)),
        contentAlignment = Alignment.Center
    ) {
        if (art.isNotBlank()) AsyncImage(
            model = ImageRequest.Builder(LocalContext.current).data(art).crossfade(true).build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().alpha(0.5f)
        )
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(
            listOf(Color(if (art.isNotBlank()) 0x8C0B0C10 else 0xFF1B1D24), Color(if (art.isNotBlank()) 0xEB07080A else 0xFF07080A)),
            radius = 1400f
        )))
        // The channel's own colour, a soft light behind its logo.
        val tone = LeXiaLive.toneOf(item.key)
        if (tone != 0) Box(Modifier.fillMaxSize().background(Brush.radialGradient(
            listOf(Color(tone).copy(alpha = 0.26f), Color.Transparent),
            radius = 900f
        )))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // The logo alone, large (TV, 7 Aralık: a logo with its own white square sat in a grey
            // box, a box in a box). Only a channel without a logo gets the glass tile and its initials.
            // Its corners rounded on the picture itself, whatever its shape.
            var ratio by remember(item.logo) { mutableStateOf(0f) }
            val logoH = if (ratio > 0f) minOf(140f, 260f / ratio).dp else 140.dp
            if (item.logo.isNotBlank()) AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(item.logo).crossfade(true).build(),
                contentDescription = item.name,
                contentScale = ContentScale.Fit,
                onSuccess = { st ->
                    val d = st.painter.intrinsicSize
                    if (d.width > 0f && d.height > 0f) ratio = (d.width / d.height).coerceIn(0.4f, 4f)
                },
                modifier = if (ratio > 0f) Modifier.height(logoH).aspectRatio(ratio).clip(RoundedCornerShape(18.dp))
                else Modifier.size(width = 260.dp, height = 140.dp)
            ) else Box(
                Modifier.size(width = 236.dp, height = 132.dp).shadow(30.dp, shape).clip(shape)
                    .background(Color.White.copy(alpha = 0.07f))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), shape),
                contentAlignment = Alignment.Center
            ) {
                Text(initials(item.name), style = TextStyle(fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.85f)))
            }
            Row(Modifier.padding(top = 26.dp), verticalAlignment = Alignment.CenterVertically) {
                if (item.number > 0) Text(
                    "${item.number}",
                    style = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.55f), fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(end = 12.dp)
                )
                Text(
                    item.name,
                    style = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (item.title.isNotBlank()) Text(
                item.title,
                style = TextStyle(fontSize = 16.sp, color = Color.White.copy(alpha = 0.6f), textAlign = TextAlign.Center),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp).width(560.dp)
            )
            val failed = c.note == LeXiaLiveController.GAVE_UP
            val onAir = radio && showing
            if (failed || onAir) Spacer(Modifier.height(28.5.dp)) else OpeningLine(Modifier.padding(top = 26.dp).width(180.dp))
            Text(
                when {
                    failed -> if (radio) "Bu istasyon şu an açılmıyor  ·  OK ile başka kanal seç" else "Bu kanal şu an açılmıyor  ·  OK ile başka kanal seç"
                    onAir -> c.note.ifBlank { "Radyo  ·  yayında" }
                    else -> c.note.ifBlank { "açılıyor…" }
                },
                style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.6f), letterSpacing = 0.3.sp),
                modifier = Modifier.padding(top = 14.dp)
            )
        }
    }
}

/**
 * While ▲ ▼ move through the channels: their logos down the right edge, sliding as the remote
 * moves, the one landed on large and bright in the middle, its neighbours smaller and fading.
 */
@androidx.media3.common.util.UnstableApi
@Composable
private fun LogoStrip(c: LeXiaLiveController) {
    val now = produceState(SystemClock.elapsedRealtime(), c.stripUntil) {
        while (SystemClock.elapsedRealtime() < c.stripUntil) {
            value = SystemClock.elapsedRealtime()
            delay(120)
        }
        value = SystemClock.elapsedRealtime()
    }
    val shown = now.value < c.stripUntil && !c.open
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(if (shown) 140 else 380), label = "strip")
    val keys = c.stepKeys
    val at = keys.indexOf(c.cardKey)
    // The strip follows the remote smoothly (a whole channel per press).
    val target = at.coerceAtLeast(0).toFloat()
    val pos by animateFloatAsState(target, tween(200), label = "stripPos")
    if (alpha <= 0.001f || keys.size < 2 || at < 0) return
    val step = 78f
    Box(Modifier.fillMaxSize().alpha(alpha)) {
        Box(
            Modifier.align(Alignment.CenterEnd).padding(end = 36.dp).width(150.dp).fillMaxHeight()
                .background(Brush.horizontalGradient(listOf(Color.Transparent, Color(0x99000000)))),
            contentAlignment = Alignment.Center
        ) {
            val near = (-3..3).map { at + it }
            for (i in near) {
                val k = keys[((i % keys.size) + keys.size) % keys.size]
                val item = LeXiaLive.get(k) ?: continue
                val d = i - pos
                val far = kotlin.math.abs(d)
                if (far > 3.2f) continue
                val big = (1f - far.coerceAtMost(1f))
                Box(
                    // The next channels above, as ▲ goes to them.
                    Modifier.offset(y = (-d * step).dp)
                        .graphicsLayer {
                            val sc = 0.78f + 0.32f * big
                            scaleX = sc
                            scaleY = sc
                            this.alpha = (1f - far / 3.4f).coerceIn(0f, 1f) * (0.55f + 0.45f * big)
                        }
                ) {
                    Logo(item, false, Modifier.size(width = 112.dp, height = 62.dp)
                        .then(if (far < 0.5f) Modifier.border(1.5.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(7.dp)) else Modifier))
                }
            }
        }
    }
}

/**
 * The last picture of the way left, where the player's picture was (the player's own picture and
 * loading screen are under it), with a small note at the top while the other way opens.
 */
@Composable
private fun FrozenFrame(frame: LeXiaFailover.Frame, note: String) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val image = remember(frame) { frame.bitmap.asImageBitmap() }
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onGloballyPositioned { origin = it.positionInWindow() }
    ) {
        androidx.compose.foundation.Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier
                .offset { androidx.compose.ui.unit.IntOffset(frame.left - origin.x.toInt(), frame.top - origin.y.toInt()) }
                .size(with(density) { frame.width.toDp() }, with(density) { frame.height.toDp() })
        )
        if (note.isNotBlank()) Text(
            note,
            style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 28.dp)
                .clip(RoundedCornerShape(20.dp)).background(Glass)
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(20.dp))
                .padding(horizontal = 18.dp, vertical = 8.dp)
        )
    }
}

/** Radio stations' keys in the channel list (LeXia's own list adds them). */
private const val RADIO_KEY = "r:"

/** A thin line with a light gliding along it: something is on its way. */
@Composable
private fun OpeningLine(modifier: Modifier) {
    val glide = androidx.compose.animation.core.rememberInfiniteTransition(label = "line")
    val x by glide.animateFloat(
        -0.35f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(tween(1100, easing = androidx.compose.animation.core.FastOutSlowInEasing)),
        label = "x"
    )
    Box(modifier.height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.12f))) {
        Box(
            Modifier.fillMaxWidth(0.35f).fillMaxHeight()
                .graphicsLayer { translationX = x * size.width / 0.35f }
                .clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.85f))
        )
    }
}

/**
 * The channel's logo, name and what is on, bottom left: for a few seconds after a change (▲ ▼ show
 * the one they land on at once), longer with ▶ or Info, which also show the remote's keys.
 */
@androidx.media3.common.util.UnstableApi
@Composable
private fun ChannelCard(c: LeXiaLiveController) {
    // Ticks only while the card is up (it ran four times a second for the whole viewing).
    val now = produceState(SystemClock.elapsedRealtime(), c.cardUntil) {
        while (SystemClock.elapsedRealtime() < c.cardUntil) {
            value = SystemClock.elapsedRealtime()
            delay(250)
        }
        value = SystemClock.elapsedRealtime()
    }
    val ui by c.playerState.collectAsState()
    val item = LeXiaLive.get(c.cardKey)
    val shown = now.value < c.cardUntil && !c.open && !ui.showControls && !c.coverShown && item != null
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(320), label = "card")
    if (alpha <= 0f || item == null) return
    val shape = RoundedCornerShape(22.dp)
    val tone = LeXiaLive.toneOf(item.key)
    val glow = if (tone != 0) Color(tone) else Color.Black
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.BottomStart)
                .padding(start = 48.dp, bottom = 40.dp)
                .offset(y = (14 * (1f - alpha)).dp)
                .alpha(alpha)
                .shadow(24.dp, shape, ambientColor = glow, spotColor = glow)
                .clip(shape)
                .background(Glass)
                .background(Brush.horizontalGradient(listOf(glow.copy(alpha = if (tone != 0) 0.16f else 0f), Color.Transparent)))
                .border(1.dp, if (tone != 0) glow.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.12f), shape)
                .padding(14.dp)
        ) {
            LiveHeader(item, c.pending.isNotBlank())
            if (c.cardLong) Row(
                Modifier.padding(top = 14.dp, start = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                KeyHint("▲ ▼", "Kanal")
                KeyHint("OK", "Kanal listesi")
                if (item.page) KeyHint("▶", if (item.meta.startsWith("Film")) "Filmin sayfası" else "Dizinin sayfası")
                else KeyHint("◀", "Kategoriler")
                KeyHint("Kırmızı", "Rehber")
            }
        }
    }
}

@Composable
private fun KeyHint(key: String, what: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            key,
            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.85f)),
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.12f))
                .padding(horizontal = 7.dp, vertical = 2.dp)
        )
        Text(
            what,
            style = TextStyle(fontSize = 12.5.sp, color = Color.White.copy(alpha = 0.55f)),
            modifier = Modifier.padding(start = 7.dp)
        )
    }
}

/**
 * The channel as a TV shows it: its logo, "CANLI", its number and name, the programme on now in
 * large letters, how far it has gone, until when, and what comes next. [moving]: ▲ ▼ are on their
 * way through the channels and this one is not open yet.
 */
@Composable
private fun LiveHeader(item: LeXiaLive.Item, moving: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Logo(item, false, Modifier.size(width = 104.dp, height = 58.dp))
        Column(Modifier.padding(start = 16.dp, end = 10.dp).width(460.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "CANLI",
                    style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp, color = Color.White),
                    modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(LiveRed).padding(horizontal = 7.dp, vertical = 2.dp)
                )
                if (item.number > 0) Text(
                    "${item.number}",
                    style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(start = 10.dp)
                )
                Text(
                    item.name,
                    style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.85f)),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = if (item.number > 0) 8.dp else 10.dp).weight(1f, fill = false)
                )
                LeXiaLive.qualityOf(item.key).takeIf { it.isNotEmpty() }?.let { QualityChip(it, false, Modifier.padding(start = 9.dp)) }
                // Where the channel playing comes from now ("Abonelik", "Kool Türkiye"): it changes when a stall moves it to another way.
                if (!moving && item.key == LeXiaLive.current) LeXiaLive.playingFrom.takeIf { it.isNotBlank() }?.let { QualityChip(it, false, Modifier.padding(start = 9.dp)) }
                if (moving) Text(
                    "açılıyor…",
                    style = TextStyle(fontSize = 12.sp, color = Color.White.copy(alpha = 0.45f)),
                    modifier = Modifier.padding(start = 10.dp)
                )
            }
            Text(
                item.title.ifBlank { "Program bilgisi yok" },
                style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = if (item.title.isBlank()) 0.6f else 1f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp)
            )
            // The programme known as a film or series: what it is.
            if (item.meta.isNotBlank()) Text(
                item.meta,
                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.7f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp)
            )
            if (item.until.isNotBlank() || item.progress >= 0f) Row(Modifier.padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                if (item.progress >= 0f) Progress(item.progress, false, Modifier.width(170.dp))
                if (item.until.isNotBlank()) Text(
                    item.until,
                    style = TextStyle(fontSize = 12.5.sp, color = Color.White.copy(alpha = 0.6f)),
                    modifier = Modifier.padding(start = if (item.progress >= 0f) 12.dp else 0.dp)
                )
            }
            if (item.next.isNotBlank()) Text(
                "Sonra: ${item.next}",
                style = TextStyle(fontSize = 12.5.sp, color = Color.White.copy(alpha = 0.45f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

/**
 * In the player's own controls while live TV plays: the channel playing in place of a film's title
 * (it was "Canlı TV" twice and "Canlı · 1 dk izlendi"). Nothing when it is not live TV.
 */
@Composable
fun LeXiaLiveControlsInfo() {
    LeXiaLive.get(LeXiaLive.current)?.let { LiveHeader(it) }
}

/**
 * The player asks this when a source is switched: while live TV plays in a running ExoPlayer, the
 * channel changes inside it instead of the player being taken down and built again (about a second
 * saved on every change; the player's own in-place path).
 */
fun lexiaKeepPlayerOnSwitch(exoRunning: Boolean): Boolean {
    if (LeXiaLive.rebuildOnce) {
        LeXiaLive.rebuildOnce = false
        return false
    }
    return LeXiaLive.on && exoRunning
}

/**
 * The player's MPEG-TS reading. Live TV adds two things a TV box does: frames are found without the
 * stream's own markers, and a channel can start on a frame that is not a full IDR frame. Without
 * them such a channel stays black, "yükleniyor", for ever (Media3's troubleshooting guide); the
 * cost is a moment of blocky picture as it starts. Films are read as before.
 */
fun lexiaTsFlags(base: Int): Int =
    if (LeXiaLive.building || LeXiaLive.on) base or
        androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS or
        androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES
    else base

/** Live TV plays and its channel is known: the controls show [LeXiaLiveControlsInfo]. */
fun lexiaLiveChannelShown(): Boolean = LeXiaLive.on && LeXiaLive.get(LeXiaLive.current) != null

/** A reminder over live TV: top right, the programme starting and "OK ile geç". */
@androidx.media3.common.util.UnstableApi
@Composable
private fun ReminderCard(c: LeXiaLiveController) {
    val r = c.reminder
    val alpha by animateFloatAsState(if (r != null) 1f else 0f, tween(280), label = "reminder")
    var last by androidx.compose.runtime.remember { mutableStateOf<Triple<String, String, String>?>(null) }
    if (r != null) last = r
    val shown = last ?: return
    if (alpha <= 0.001f) return
    val shape = RoundedCornerShape(22.dp)
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.TopEnd).padding(top = 30.dp, end = 40.dp)
                .offset(y = (-12 * (1f - alpha)).dp).alpha(alpha)
                .shadow(24.dp, shape).clip(shape).background(Glass)
                .border(1.dp, Color.White.copy(alpha = 0.12f), shape)
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .width(340.dp)
        ) {
            Text(
                "HATIRLATICI",
                style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.9.sp, color = Color(0xFFFF9F0A))
            )
            Text(
                shown.second,
                style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp)
            )
            Text(
                "${shown.third} · başlıyor",
                style = TextStyle(fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                KeyHint("OK", "Kanala geç")
                KeyHint("Geri", "Kapat")
            }
        }
    }
}

/** The number typed with the number keys, large at the top right, and the channel it names. */
@androidx.media3.common.util.UnstableApi
@Composable
private fun TypedNumber(c: LeXiaLiveController) {
    if (c.digits.isEmpty()) return
    val found = c.typed()
    val shape = RoundedCornerShape(20.dp)
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.TopEnd).padding(top = 30.dp, end = 40.dp)
                .shadow(24.dp, shape).clip(shape).background(Glass)
                .border(1.dp, Color.White.copy(alpha = 0.12f), shape)
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.End
        ) {
            Text(c.digits, style = TextStyle(fontSize = 46.sp, fontWeight = FontWeight.Bold, color = Color.White))
            Text(
                found?.name ?: "…",
                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.6f), textAlign = TextAlign.End),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(180.dp)
            )
        }
    }
}

/**
 * Watches live TV's sound for the two faults heard as "picture, no sound" and "the sound keeps
 * breaking" (after OwnTV's audio watchdog, written anew): the sink says it failed; a sound track
 * was handed over but the sound never started moving in [NO_SOUND_MS] of playing time (a TV that
 * took Dolby and plays silence); or [UNDERRUNS] underruns in [UNDERRUN_WINDOW_MS].
 */
@androidx.media3.common.util.UnstableApi
internal class LiveSoundWatch : androidx.media3.exoplayer.analytics.AnalyticsListener {
    @Volatile private var armed = false
    @Volatile private var moving = false
    @Volatile private var failed = false
    private var playedMs = 0L
    private val underruns = ArrayDeque<Long>()

    fun reset() {
        armed = false; moving = false; failed = false; playedMs = 0L
        synchronized(underruns) { underruns.clear() }
    }

    /** [dt]: milliseconds just played. True once the sound is taken for broken. */
    fun poll(dt: Long): Boolean {
        if (failed) return true
        if (armed && !moving) {
            playedMs += dt
            if (playedMs >= NO_SOUND_MS) failed = true
        }
        return failed
    }

    override fun onAudioInputFormatChanged(
        eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
        format: androidx.media3.common.Format,
        decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?
    ) {
        armed = true
        moving = false
        playedMs = 0L
    }

    override fun onAudioPositionAdvancing(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
        moving = true
    }

    override fun onAudioUnderrun(
        eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
        bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long
    ) {
        val now = SystemClock.elapsedRealtime()
        synchronized(underruns) {
            underruns.addLast(now)
            while (underruns.isNotEmpty() && now - underruns.first() > UNDERRUN_WINDOW_MS) underruns.removeFirst()
            if (underruns.size >= UNDERRUNS) failed = true
        }
    }

    override fun onAudioSinkError(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, audioSinkError: Exception) {
        // A gap in the stream's own timestamps mends itself; it is not the TV's fault.
        if (audioSinkError is androidx.media3.exoplayer.audio.AudioSink.UnexpectedDiscontinuityException) return
        failed = true
    }

    companion object {
        const val NO_SOUND_MS = 6_000L
        const val UNDERRUNS = 4
        const val UNDERRUN_WINDOW_MS = 10_000L
    }
}
