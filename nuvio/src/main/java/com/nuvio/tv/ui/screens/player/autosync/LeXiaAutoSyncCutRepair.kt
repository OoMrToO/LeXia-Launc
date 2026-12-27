package com.nuvio.tv.ui.screens.player.autosync

import com.nuvio.tv.ui.screens.player.SubtitleSyncCue
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * LeXia (27 Aralık): a subtitle that slips in the middle of the film is put right from there on. The film and
 * the subtitle come from different cuts (a scene more or less, an advert break, another opening): before the join
 * one shift is right, after it another. [LeXiaAutoSyncCutCheck] only refused such a match; here, when its windows
 * show two to [MAX_SECTIONS] clear sections, each takes its own shift and the join is found line by line.
 *
 * The idea is NuvioTV 823368ff's local cut alignment, without its rewrite of the whole AutoSync. Strict: only
 * windows with a clear majority count, every section must meet the film's own lines, and the outcome goes
 * through the same check again. Anything less stays refused, as before.
 */
internal object LeXiaAutoSyncCutRepair {
    private const val MAX_SECTIONS = 4
    /** Two sections differ at least this much. */
    private const val MIN_STEP_MS = 1_500L
    /** Windows of one section agree within this. */
    private const val SAME_MS = 500L
    /** Windows a section needs. */
    private const val MIN_WINDOWS = 2
    private const val TOLERANCE_MS = 300L
    /** The share of a section's lines that must start with one of the film's. */
    private const val MIN_MATCHED = 0.6
    const val SOURCE = "lexia-cut-repair"

    private class Section(val shift: Long, val first: Int, val last: Int)

    /** [result] with every section on its own shift; null when that is not certain. */
    fun repair(
        reference: List<SubtitleSyncCue>,
        result: AutoSyncTimelineRetimeResult,
        windows: List<LeXiaAutoSyncCutCheck.Window>,
        cancellationCheck: (() -> Unit)? = null,
    ): AutoSyncTimelineRetimeResult? {
        val cues = result.cues
        // The join is a place in time: the lines must stand in its order.
        for (i in 1 until cues.size) if (cues[i].originalStartTimeMs < cues[i - 1].originalStartTimeMs) return null
        val sections = sections(windows) ?: return null
        val starts = LongArray(reference.size) { reference[it].startTimeMs }.also { it.sort() }
        fun mapped(ms: Long) = (ms * result.alignmentScale + result.alignmentInterceptMs).roundToLong()
        val at = LongArray(cues.size) { mapped(cues[it].originalStartTimeMs) }
        val shifts = LongArray(cues.size)
        val hidden = BooleanArray(cues.size)
        fun meets(i: Int, shift: Long) = nearest(starts, at[i] + shift) <= TOLERANCE_MS

        var from = 0
        var least = 1.0
        val joins = ArrayList<IntRange>()
        for ((n, section) in sections.withIndex()) {
            cancellationCheck?.invoke()
            val next = sections.getOrNull(n + 1)
            val (last, first) = if (next == null) cues.lastIndex to cues.size else join(section, next, cues, at, ::meets) ?: return null
            if (last < from) return null
            for (i in from until first) {
                shifts[i] = section.shift
                hidden[i] = i > last
            }
            val matched = (from..last).count { meets(it, section.shift) }.toDouble() / (last - from + 1)
            if (matched < MIN_MATCHED) return null
            least = minOf(least, matched)
            if (next != null) joins.add(last..first)
            from = first
        }
        val put = cues.mapIndexed { i, cue ->
            val start = (at[i] + shifts[i]).coerceAtLeast(0L)
            val end = (mapped(cue.originalEndTimeMs) + shifts[i]).coerceAtLeast(start + 1L)
            cue.copy(startTimeMs = start, endTimeMs = if (hidden[i]) start + 1L else end)
        }
        val off = LongArray(put.size) { nearest(starts, put[it].startTimeMs) }.also { it.sort() }
        // The section furthest from the subtitle as it came speaks for the whole: a shift under the viewer's
        // tolerance in one half must not leave the other half as it is.
        val main = sections.maxBy { abs(mapped(cues[it.first].originalStartTimeMs) + it.shift - cues[it.first].originalStartTimeMs) }
        val repaired = result.copy(
            cues = put,
            confident = true,
            rejectReason = null,
            alignmentSource = SOURCE,
            targetCoverage = minOf(result.targetCoverage, least),
            medianGroupResidualMs = off[off.size / 2].toDouble(),
        )
        // The same look at the outcome: no part of it may still stand elsewhere (a window over a join sees both shifts).
        val left = LeXiaAutoSyncCutCheck.windows(reference, repaired, cancellationCheck)
            .filter { w -> joins.none { it.first < w.from + w.count && it.last >= w.from } }
        if (left.any { it.sure && abs(it.shift ?: 0L) >= MIN_STEP_MS }) return null
        return repaired.copy(alignmentInterceptMs = result.alignmentInterceptMs + main.shift)
    }

    /** The windows gathered into sections, in order; null when they do not tell a clean story. */
    private fun sections(windows: List<LeXiaAutoSyncCutCheck.Window>): List<Section>? {
        val sure = windows.filter { it.sure && it.shift != null }
        // Most of the film must speak clearly.
        if (sure.size < windows.size - MAX_SECTIONS) return null
        val runs = ArrayList<MutableList<LeXiaAutoSyncCutCheck.Window>>()
        for (w in sure) {
            val run = runs.lastOrNull()
            if (run != null && abs(run.last().shift!! - w.shift!!) <= SAME_MS && abs(run.first().shift!! - w.shift) <= SAME_MS) run.add(w)
            else runs.add(mutableListOf(w))
        }
        if (runs.size !in 2..MAX_SECTIONS || runs.any { it.size < MIN_WINDOWS }) return null
        val found = runs.map { run ->
            Section(run.map { it.shift!! }.sorted()[run.size / 2], run.first().from, run.last().from + run.last().count)
        }
        for (i in 1 until found.size) if (abs(found[i].shift - found[i - 1].shift) < MIN_STEP_MS) return null
        // Away and back again is no cut: a passage told otherwise, or two films' lines that happen to meet.
        if (abs(found.first().shift - found.last().shift) < MIN_STEP_MS) return null
        return found
    }

    /**
     * The last line of [a] and the first of [b]: the two that let the most lines meet the film while the film's
     * time only goes on. Where the film is shorter than the subtitle, lines are left between them: those of the
     * scene it lacks, not shown (they would come over their neighbours').
     */
    private fun join(a: Section, b: Section, cues: List<AutoSyncRetimedCue>, at: LongArray, meets: (Int, Long) -> Boolean): Pair<Int, Int>? {
        // The windows beside the join reach over it by a part of themselves: looked for on both sides of it.
        val margin = maxOf(20, (a.last - a.first) / 4)
        val low = (minOf(a.last, b.first) - margin).coerceAtLeast(a.first)
        val high = (maxOf(a.last, b.first) + margin).coerceAtMost(b.last - 1)
        if (high <= low) return null
        val span = high - low + 1
        // Up to each line, how many of [low]..[high] meet the film as [a]'s; from each on, as [b]'s.
        val asA = IntArray(span + 1)
        for (i in 0 until span) asA[i + 1] = asA[i] + if (meets(low + i, a.shift)) 1 else 0
        val asB = IntArray(span + 1)
        for (i in span - 1 downTo 0) asB[i] = asB[i + 1] + if (meets(low + i, b.shift)) 1 else 0
        var best = -1
        var quiet = Long.MIN_VALUE
        var place: Pair<Int, Int>? = null
        var first = low + 1
        for (last in low until high) {
            val ends = at[last] + a.shift
            first = maxOf(first, last + 1)
            while (first <= high && at[first] + b.shift <= ends) first++
            if (first > high) break
            val score = asA[last - low + 1] + asB[first - low]
            // Among equals, the longest silence: scenes change there.
            val gap = at[first] + b.shift - ends - (cues[last].originalEndTimeMs - cues[last].originalStartTimeMs)
            if (score > best || score == best && gap > quiet) {
                best = score
                quiet = gap
                place = last to first
            }
        }
        return place
    }

    private fun nearest(starts: LongArray, time: Long): Long {
        val pos = starts.binarySearch(time)
        if (pos >= 0) return 0L
        val right = -pos - 1
        val after = if (right < starts.size) starts[right] - time else Long.MAX_VALUE
        val before = if (right > 0) time - starts[right - 1] else Long.MAX_VALUE
        return minOf(after, before)
    }
}
