package com.nuvio.tv

/**
 * Oynatma kurtarma (15 Aralık): while a film plays, a source that keeps stopping (or stops for
 * long, freezes, or loses its picture or sound) is replaced by the next best source of the same
 * film or episode, in the player, from the same minute, without the source page.
 *
 * The parts:
 * - [Policy] (plain Kotlin, clock passed in, tested without a TV) decides *when*: not on one short
 *   load, not while the viewer has paused, not right after a jump, not offline, a few switches per
 *   film at most and a rest between them, never again once the viewer chose a source themselves.
 * - [diagnose] tells a dropped or slow connection (switching would not help) from a source that
 *   fails while another answers well (switching helps), from small test reads of the candidates.
 * - LeXia's source page lends its own ranked list through [options] (its order already knows the
 *   TV, Türkçe dublaj, the picture class and every site's record: SourceMemory) and learns what
 *   happened through [report].
 *
 * What it is not: the player has one engine at a time, so the switch is a short reload under the
 * last picture (StillFrame), not a seamless cut. The new source is test-read first, while the old
 * one still plays, and is only kept once its picture really moves; if every candidate fails, the
 * old source comes back at the same minute.
 */
object LeXiaRescue {

    /** A source the player may switch to: what LeXia's source page knows of it. */
    class Option(
        val url: String,
        val headers: Map<String, String>,
        val name: String,
        val addonName: String,
        val description: String,
        /** The size in bytes when known (0): for the player's own record of the file. */
        val sizeBytes: Long = 0L,
        val fileName: String = "",
        /** What the provider says the source is ("hls"); empty when it does not. */
        val streamType: String = ""
    )

    /**
     * Set by LeXia's source page while its player is up: the best sources it would try next, in its
     * order, leaving out [current] and every address in the tried set. Called off the main thread.
     */
    @Volatile var options: ((current: String, tried: Set<String>) -> List<Option>)? = null

    /**
     * Set by LeXia's source page: what a switch did. ok: the new source's picture moved ([startMs]
     * until then). Not ok: why ([REASON_NO_START], [REASON_ERROR], [REASON_BROKEN], [REASON_DEAD]).
     */
    @Volatile var report: ((option: Option, ok: Boolean, reason: String, startMs: Long) -> Unit)? = null

    /** The episode the player is on ("2:6"), told before [options] is asked: it may have gone on from the one it was opened with. */
    @Volatile var at = ""

    /** LeXia is changing the source itself, and says so in its own line. */
    @Volatile var switching = false

    const val REASON_NO_START = "rescue:noStart"
    const val REASON_ERROR = "rescue:error"
    const val REASON_BROKEN = "rescue:broken"
    const val REASON_DEAD = "rescue:dead"
    /** It had played and broke down, and another one took over: not tried again, and no more is held against its site. */
    const val REASON_LEFT = "rescue:left"

    /** What a small test read of a source said. */
    class Probe(
        /** It answered with video bytes (or a playlist). */
        val ok: Boolean,
        /** It answered with an HTTP error (the link is dead, not the line slow). */
        val refused: Boolean,
        /** Bytes per second read; 0 when unknown (a playlist, or nothing read). */
        val rate: Long,
        val ms: Long,
        /**
         * It answered "busy, ask later" (408, 429, 5xx): the link is not dead and the line is not
         * slow, so it is neither reported as dead nor taken as a sign of a slow connection.
         */
        val busy: Boolean = false,
        /** How long the server asked to wait (its Retry-After), 0 when it did not say. */
        val retryAfterMs: Long = 0L
    )

    /** An HTTP answer that means "busy, try later" rather than "this link is dead". */
    fun busyStatus(code: Int): Boolean =
        code == 408 || code == 425 || code == 429 || (code in 500..599 && code != 501 && code != 505)

    /**
     * A Retry-After header in milliseconds from [nowMs]: seconds ("120") or an HTTP date. 0 when
     * missing or unreadable; at most [MAX_RETRY_AFTER_MS], so a wrong date cannot stop rescue for good.
     */
    fun retryAfterMs(value: String?, nowMs: Long = System.currentTimeMillis()): Long {
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) return 0L
        val ms = v.toLongOrNull()?.let { it * 1000L }
            ?: runCatching {
                val f = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US)
                f.timeZone = java.util.TimeZone.getTimeZone("GMT")
                f.parse(v)!!.time - nowMs
            }.getOrDefault(0L)
        return ms.coerceIn(0L, MAX_RETRY_AFTER_MS)
    }

    /** How long rest lasts after the candidates asked to wait: the policy's rest, or longer when they asked. */
    fun restAfter(probes: List<Probe>): Long =
        maxOf(REST_MS, probes.maxOfOrNull { it.retryAfterMs } ?: 0L)

    enum class Verdict {
        /** The connection itself is down or slow for every source: switching would not help. */
        NETWORK,
        /** Another source answers well: the one playing is at fault. */
        SOURCE,
        /** Nothing usable answered and the line seems fine: the candidates are dead too. */
        NONE
    }

    /**
     * Tells a connection problem from a source problem. [online]: the TV has a working connection
     * (Android checked it). [probes]: the test reads of the candidates, in order.
     */
    fun diagnose(online: Boolean, probes: List<Probe>): Verdict {
        if (!online) return Verdict.NETWORK
        if (probes.any { it.ok && (it.rate == 0L || it.rate >= GOOD_RATE) }) return Verdict.SOURCE
        // Every candidate read slowly or timed out (none refused outright, none busy): the line is the trouble.
        val answered = probes.filter { !it.refused && !it.busy }
        if (probes.isNotEmpty() && answered.size == probes.size && answered.all { !it.ok || it.rate in 1 until GOOD_RATE }) {
            return Verdict.NETWORK
        }
        // Some answered but slowly, the rest refused: the slow one still beats a stall.
        if (probes.any { it.ok }) return Verdict.SOURCE
        return Verdict.NONE
    }

    /** About 6 Mbit/s: what a 1080p film needs to keep going (a 4K one needs more, a test read is short). */
    const val GOOD_RATE = 750_000L

    /** What the policy says now. */
    enum class Need {
        NOTHING,
        RESCUE,
        OFFLINE,
        /** A problem, but the viewer chose this source: only said, not changed. */
        ADVISE
    }

    /**
     * When to look for another source. Feed it the player's state ([on], about once a second and on
     * every change) and the jumps ([seeked]); it answers [Need.RESCUE] once a problem is real.
     */
    class Policy(private val clock: () -> Long) {
        private val stallStarts = ArrayDeque<Long>()
        private val stallEnds = ArrayDeque<Pair<Long, Long>>()
        private var stallSince = -1L
        private var started = false
        private var seekAt = Long.MIN_VALUE / 2
        private var restUntil = Long.MIN_VALUE / 2
        private var frozenSince = -1L
        private var lastPos = -1L
        var switches = 0
            private set
        /** The viewer chose a source in the player: LeXia does not switch by itself any more. */
        var manual = false
            private set
        var givenUp = false
            private set

        fun seeked() {
            seekAt = clock()
            stallSince = -1L
            frozenSince = -1L
        }

        fun chosenByHand() { manual = true }

        /** Another episode (or film) began: a fresh count. [keepManual]: the viewer's choice holds on. */
        fun newTitle(keepManual: Boolean) {
            switches = 0
            givenUp = false
            started = false
            if (!keepManual) manual = false
            reset(Long.MIN_VALUE / 2)
        }

        /** A switch happened (kept or not): the next source gets a fresh record and some rest. */
        fun switched() {
            switches++
            started = false
            reset(clock() + AFTER_SWITCH_MS)
            if (switches >= MAX_SWITCHES) givenUp = true
        }

        /** Looked and found nothing better (or the line is slow): rest for [ms] before looking again. */
        fun rest(ms: Long) = reset(clock() + ms)

        fun giveUp() { givenUp = true }

        private fun reset(until: Long) {
            restUntil = until
            stallStarts.clear()
            stallEnds.clear()
            stallSince = -1L
            frozenSince = -1L
        }

        /**
         * The player now. [paused]: the viewer paused it (not a stall). [buffering]: it waits for
         * data. [position]: where it is. [online]: the TV has a working connection.
         * [broken]: the picture or sound is missing, or the player shows an error, after it played.
         */
        fun on(paused: Boolean, buffering: Boolean, position: Long, online: Boolean, broken: Boolean = false): Need {
            val now = clock()
            // A pause is never a stall, and the stall it interrupts is over.
            val playing = !paused
            if (playing && !buffering) started = true
            // A stall's start and end.
            if (buffering && started && !paused) {
                if (stallSince < 0 && now - seekAt > AFTER_SEEK_MS) {
                    stallSince = now
                    stallStarts.addLast(now)
                }
            } else if (stallSince >= 0) {
                stallEnds.addLast(stallSince to now)
                stallSince = -1L
            }
            // Frozen: it says it plays, nothing loads, and the minute does not move.
            if (playing && !buffering && started && position >= 0 && position == lastPos && now - seekAt > AFTER_SEEK_MS) {
                if (frozenSince < 0) frozenSince = now
            } else {
                frozenSince = -1L
            }
            lastPos = position
            while (stallStarts.isNotEmpty() && now - stallStarts.first() > WINDOW_MS) stallStarts.removeFirst()
            while (stallEnds.isNotEmpty() && now - stallEnds.first().second > WINDOW_MS) stallEnds.removeFirst()

            if (givenUp || !started || now < restUntil) return Need.NOTHING
            // Paused by the viewer: never switched under them.
            if (paused) return Need.NOTHING
            val problem = broken || problemNow(now)
            if (!problem) return Need.NOTHING
            return when {
                !online -> Need.OFFLINE
                manual -> Need.ADVISE
                else -> Need.RESCUE
            }
        }

        private fun problemNow(now: Long): Boolean {
            val current = if (stallSince >= 0) now - stallSince else 0L
            if (current >= LONG_STALL_MS) return true
            if (frozenSince >= 0 && now - frozenSince >= FROZEN_MS) return true
            // Stalls that keep coming back: counted only while one is going on (it is not over by itself).
            val felt = stallEnds.count { (a, b) -> b - a >= MIN_STALL_MS }
            if (current >= MIN_STALL_MS && felt + 1 >= REPEATED) return true
            val waited = stallEnds.sumOf { (a, b) -> b - a } + current
            return current >= MIN_STALL_MS && waited >= WINDOW_WAIT_MS
        }
    }

    /** A wait shorter than this is not felt as a stop (as [LeXiaStalls.MIN_STALL_MS]). */
    const val MIN_STALL_MS = 1_000L
    /** One stop this long is enough. */
    const val LONG_STALL_MS = 12_000L
    /** This many felt stops within [WINDOW_MS] (the last one still going) is enough. */
    const val REPEATED = 3
    /** Or this much waiting in all within [WINDOW_MS]. */
    const val WINDOW_WAIT_MS = 25_000L
    const val WINDOW_MS = 3 * 60_000L
    /** The minute standing still while playing this long: the picture froze. */
    const val FROZEN_MS = 10_000L
    /** Loading this soon after a jump is the jump's. */
    const val AFTER_SEEK_MS = 4_000L
    /** A new source is given this long before it can be judged. */
    const val AFTER_SWITCH_MS = 2 * 60_000L
    /** At most this many switches per film or episode: never a loop. */
    const val MAX_SWITCHES = 3
    /** At most this many candidates tried in one rescue before going back to the old source. */
    const val MAX_TRIES = 2
    /** How long a new source has to move its picture. */
    const val VERIFY_MS = 25_000L
    /** Rest after "the line is slow" or "nothing better": the same question is not asked every second. */
    const val REST_MS = 3 * 60_000L
    /** How long the paused search may run again when there is no candidate yet. */
    const val SEARCH_MS = 15_000L
    /** The longest wait a server's Retry-After can ask for. */
    const val MAX_RETRY_AFTER_MS = 10 * 60_000L
}
