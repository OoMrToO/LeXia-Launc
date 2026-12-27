package com.nuvio.tv.ui.screens.player.autosync

import com.nuvio.tv.ui.screens.player.SubtitleSyncCue
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * LeXia (21 Aralık): an AutoSync match whose film and subtitle come from different cuts is not
 * taken. LeXia's AutoSync fits one timeline to the whole film and, by design, rejects mid-film
 * cuts instead of repairing them; but dense dialogue let a global fit pass its gates while a
 * whole act stayed seconds off (a 6 s cut over 46 % of the lines was "synced", each line snapped
 * to a neighbouring one). This check comes after every gate passed. What it refuses goes to
 * [LeXiaAutoSyncCutRepair] first (27 Aralık): sections that clearly each have their own shift are put right.
 *
 * Taken from NuvioTV 644ff62 ("reject false AutoSync matches across different cuts":
 * MIN_WEAK_RUN, MAX_WEAK_SPREAD_MS, MIN_DISPLACEMENT_MS, the weak-run contradiction and the reused
 * peak buffer). Thirteen windows across
 * the film each vote for the offset between the reference's line starts and the fit; one run of
 * windows agreeing with the fit next to a run consistently far from it is a different cut. One
 * inconclusive window between them (one straddling the cut) is allowed, a gradual drift never
 * qualifies, and a shift the per-line anchoring already applied counts as agreement.
 */
internal object LeXiaAutoSyncCutCheck {
    // Below this many lines on either side the windows overlap too much to tell a cut (as upstream).
    private const val MIN_CUES = 400
    private const val PROBES = 13
    private const val RADIUS_MS = 90_000
    private const val BIN_MS = 100
    private const val TOLERANCE_MS = 300L
    private const val MIN_STEP_MS = 1_500L
    private const val MIN_WEAK_RUN = 3
    private const val MAX_WEAK_SPREAD_MS = 2_000L
    private const val MIN_DISPLACEMENT_MS = 4_500L
    const val REJECTION = "inconsistent local timing across sections"

    /** One of the thirteen looks: [count] lines from [from]; [sure]: a clear majority says [shift]. */
    internal class Window(val from: Int, val count: Int, val shift: Long?, val sure: Boolean)

    /** [result] itself when it holds; put right, or a non-confident copy, when two sections contradict the fit. */
    fun check(
        reference: List<SubtitleSyncCue>,
        result: AutoSyncTimelineRetimeResult?,
        cancellationCheck: (() -> Unit)? = null,
    ): AutoSyncTimelineRetimeResult? {
        if (result == null || !result.confident) return result
        val windows = windows(reference, result, cancellationCheck)
        if (windows.isEmpty() || !contradictsGlobalFit(Array(windows.size) { windows[it].shift })) return result
        return LeXiaAutoSyncCutRepair.repair(reference, result, windows, cancellationCheck)
            ?: result.copy(confident = false, rejectReason = REJECTION)
    }

    /** Each window's offset from the fit (0 when the output already took it), null when unclear; none: too few lines. */
    internal fun windows(
        reference: List<SubtitleSyncCue>,
        result: AutoSyncTimelineRetimeResult,
        cancellationCheck: (() -> Unit)? = null,
    ): List<Window> {
        val cues = result.cues
        if (cues.size < MIN_CUES || reference.size < MIN_CUES) return emptyList()
        val starts = LongArray(reference.size) { reference[it].startTimeMs }
        starts.sort()
        // The external lines under the fit alone, before any per-line anchoring.
        val mapped = LongArray(cues.size) {
            (cues[it].originalStartTimeMs * result.alignmentScale + result.alignmentInterceptMs).roundToLong()
        }
        val window = minOf(80, maxOf(35, cues.size / 14))
        val buffer = PeakBuffer()
        return List(PROBES) { p ->
            val from = if (p == PROBES - 1) {
                cues.size - window
            } else {
                ((cues.size - window).toLong() * p / (PROBES - 1)).toInt()
            }
            val clear = peak(starts, mapped, from, window, cancellationCheck, buffer)
            val offset = clear ?: buffer.tentativeShift(window)
            Window(from, window, offset?.let { accountForAnchors(it, cues, mapped, from, window) }, clear != null)
        }
    }

    // Group anchoring may already have moved this window's lines by [offset]: then it agrees.
    private fun accountForAnchors(
        offset: Long,
        cues: List<AutoSyncRetimedCue>,
        mapped: LongArray,
        from: Int,
        count: Int,
    ): Long {
        if (abs(offset) < MIN_STEP_MS) return offset
        val corrected = (from until from + count).count { i ->
            abs(cues[i].startTimeMs - mapped[i] - offset) <= TOLERANCE_MS
        }
        return if (corrected >= count * 0.55) 0L else offset
    }

    // One run must agree with the fit, the other must be consistently far away.
    // Allow one inconclusive window (e.g. straddling a cut), never a gradual ramp.
    internal fun contradictsGlobalFit(shifts: Array<Long?>): Boolean {
        for (start in 0..shifts.size - 2 * MIN_WEAK_RUN) {
            val startsAligned = abs(shifts[start] ?: continue) < MIN_STEP_MS
            var low = Long.MAX_VALUE
            var high = Long.MIN_VALUE
            var seen = 0
            var missed = false
            for (i in start until shifts.size) {
                val shift = shifts[i]
                if (shift == null) {
                    if (missed) break
                    missed = true
                    continue
                }
                val expectAligned = if (seen < MIN_WEAK_RUN) startsAligned else !startsAligned
                if (expectAligned) {
                    if (abs(shift) >= MIN_STEP_MS) break
                } else {
                    if (abs(shift) < MIN_DISPLACEMENT_MS) break
                    low = minOf(low, shift)
                    high = maxOf(high, shift)
                    if (high - low > MAX_WEAK_SPREAD_MS) break
                }
                if (++seen == 2 * MIN_WEAK_RUN) return true
            }
        }
        return false
    }

    // One histogram reused by every window. Weaker peaks only ever veto a fit.
    private class PeakBuffer {
        val bins = IntArray(2 * RADIUS_MS / BIN_MS + 1)
        var best = 0

        fun tentativeShift(count: Int): Long? {
            val votes = bins[best]
            if (votes < count * 0.30) return null
            if (bins.indices.any { abs(it - best) >= 10 && bins[it] > votes - count * 0.05 }) return null
            // Tied bins outside this neighbourhood already failed the margin check.
            var last = minOf(best + 9, bins.lastIndex)
            while (bins[last] != votes) last--
            return (best + last).toLong() * BIN_MS / 2 - RADIUS_MS
        }
    }

    private fun peak(
        starts: LongArray,
        mapped: LongArray,
        from: Int,
        count: Int,
        cancellationCheck: (() -> Unit)?,
        buffer: PeakBuffer,
    ): Long? {
        val bins = buffer.bins
        bins.fill(0)
        buffer.best = 0
        if (count < 10 || from < 0 || from + count > mapped.size) return null
        // Count each target cue at most once per 500 ms window, even for stacked captions.
        for (i in from until from + count) {
            if (i % 32 == 0) cancellationCheck?.invoke()
            val lower = mapped[i] - RADIUS_MS
            val pos = starts.binarySearch(lower)
            var j = if (pos >= 0) pos else -pos - 1
            var previous = -1
            while (j < starts.size && starts[j] <= mapped[i] + RADIUS_MS) {
                val bin = ((starts[j++] - lower + BIN_MS / 2) / BIN_MS).toInt()
                val end = minOf(bin + 2, bins.lastIndex)
                // Record the boundaries of each new range instead of incrementing all five bins.
                val start = maxOf(bin - 2, previous + 1)
                if (start <= end) {
                    bins[start]++
                    if (end < bins.lastIndex) bins[end + 1]--
                }
                previous = end
            }
        }
        // Recover the vote counts and retain the first maximum.
        var best = 0
        var votes = 0
        for (i in bins.indices) {
            votes += bins[i]
            bins[i] = votes
            if (votes > bins[best]) best = i
        }
        buffer.best = best
        if (bins[best] < count * 0.55) return null
        if (bins.indices.any { abs(it - best) >= 10 && bins[it] >= bins[best] - count * 0.15 }) return null
        val last = bins.indexOfLast { it == bins[best] }
        val coarse = (best + last).toLong() * BIN_MS / 2 - RADIUS_MS
        // Refine with one nearest start per cue, without carrying bin rounding across a cut.
        val offsets = LongArray(count)
        var matches = 0
        for (i in from until from + count) {
            val time = mapped[i] + coarse
            val pos = starts.binarySearch(time)
            val right = if (pos >= 0) pos else -pos - 1
            val nearest = when {
                right == 0 -> starts.first()
                right == starts.size -> starts.last()
                time - starts[right - 1] < starts[right] - time -> starts[right - 1]
                else -> starts[right]
            }
            if (abs(nearest - time) <= TOLERANCE_MS) offsets[matches++] = nearest - mapped[i]
        }
        if (matches == 0) return null
        offsets.sort(0, matches)
        val median = offsets[matches / 2]
        val tight = (0 until matches).count { abs(offsets[it] - median) <= 60 }
        return if (tight >= matches * 0.70) median else coarse
    }
}
