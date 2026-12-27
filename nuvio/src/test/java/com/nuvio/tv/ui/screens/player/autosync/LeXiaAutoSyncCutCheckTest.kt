package com.nuvio.tv.ui.screens.player.autosync

import com.nuvio.tv.ui.screens.player.SubtitleSyncCue
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * AutoSync and a subtitle from a different cut of the film (LeXiaAutoSyncCutCheck, 21 Aralık;
 * NuvioTV 644ff62's scenario). Before the check, the 6 s cut cases below came back "confident"
 * with 370 of 800 lines 6 s off.
 */
class LeXiaAutoSyncCutCheckTest {
    private val target = film(800, seed = 31)

    private fun film(size: Int, seed: Int): List<SubtitleSyncCue> {
        val random = Random(seed)
        var time = 10_000L
        return List(size) {
            time += random.nextLong(2_000, 7_000)
            SubtitleSyncCue(time, time + 1_400, "line $it")
        }
    }

    /** The film's own subtitle: [exact] of every five lines start where the external one does. */
    private fun reference(exact: Int, offset: (Int) -> Long): List<SubtitleSyncCue> {
        val random = Random(87)
        return target.mapIndexed { i, cue ->
            val jitter = if (i % 5 < exact) 0L else random.nextLong(600, 1_900) * if (i % 2 == 0) 1 else -1
            val start = cue.startTimeMs + offset(i) + jitter
            SubtitleSyncCue(start, start + 1_400, "reference $i")
        }.sortedBy { it.startTimeMs }
    }

    private fun sync(reference: List<SubtitleSyncCue>, external: List<SubtitleSyncCue> = target) =
        AutoSyncTimelineRetimer.retime(reference, external, 1.0, 0.0, discoverAlignment = true)

    private fun wrongLines(result: AutoSyncTimelineRetimeResult, offset: (Int) -> Long) =
        result.cues.indices.count { abs(result.cues[it].startTimeMs - (target[it].startTimeMs + offset(it))) > 1_000 }

    private val cutEarly: (Int) -> Long = { if (it < 370) -6_000L else 0L }
    private val cutLate: (Int) -> Long = { if (it < 370) 0L else 6_000L }

    @Test
    fun aDifferentCutIsPutRightFromTheJoinOn() {
        for (exact in listOf(4, 5)) for (cut in listOf(cutEarly, cutLate)) {
            val fit = sync(reference(exact, cut))!!
            // What AutoSync alone says: confident, yet hundreds of lines seconds off.
            assertTrue(fit.confident)
            assertTrue(wrongLines(fit, cut) >= 300)
            val put = LeXiaAutoSyncCutCheck.check(reference(exact, cut), fit)!!
            assertTrue(put.confident)
            assertEquals(LeXiaAutoSyncCutRepair.SOURCE, put.alignmentSource)
            assertEquals(target.size, put.cues.size)
            assertTrue("wrong lines ${wrongLines(put, cut)}", wrongLines(put, cut) <= 6)
        }
    }

    @Test
    fun theRepairedShiftIsNeverHiddenByTheViewersTolerance() {
        // One half already right, the other 6 s off: the whole must not count as "in sync already".
        for (cut in listOf(cutEarly, cutLate)) {
            val put = LeXiaAutoSyncCutCheck.check(reference(5, cut), sync(reference(5, cut)))!!
            assertTrue(put.maxAlignmentShiftMs() >= 5_500.0)
        }
    }

    @Test
    fun twoJoinsAreBothFound() {
        val steps: (Int) -> Long = { if (it < 280) 0L else if (it < 540) 6_000L else 13_000L }
        val reference = reference(5, steps)
        val fit = sync(reference)!!.copy(confident = true, alignmentScale = 1.0, alignmentInterceptMs = 0.0, cues = same())
        val put = LeXiaAutoSyncCutCheck.check(reference, fit)!!
        assertTrue(put.confident)
        assertTrue("wrong lines ${wrongLines(put, steps)}", wrongLines(put, steps) <= 10)
    }

    @Test
    fun theLinesOfASceneTheFilmLacksAreNotShown() {
        // Lines 380..399 belong to a scene the film does not have; what follows comes that much earlier.
        val lost = target[400].startTimeMs - target[380].startTimeMs
        val reference = target.filterIndexed { i, _ -> i !in 380..399 }.map {
            if (it.startTimeMs < target[380].startTimeMs) it else it.copy(startTimeMs = it.startTimeMs - lost, endTimeMs = it.endTimeMs - lost)
        }
        val fit = sync(reference)!!.copy(confident = true, alignmentScale = 1.0, alignmentInterceptMs = 0.0, cues = same())
        val put = LeXiaAutoSyncCutCheck.check(reference, fit)!!
        assertTrue("lost $lost: ${put.rejectReason}", put.confident)
        for (i in target.indices) if (i !in 376..403) {
            assertEquals(target[i].startTimeMs - (if (i >= 400) lost else 0L), put.cues[i].startTimeMs)
        }
        val shown = (380..399).count { put.cues[it].endTimeMs - put.cues[it].startTimeMs > 1 }
        val seen = (376..403).joinToString { "$it:${put.cues[it].startTimeMs - target[380].startTimeMs}+${put.cues[it].endTimeMs - put.cues[it].startTimeMs}/${put.cues[it].startTimeMs - target[it].startTimeMs}" }
        assertTrue("$shown of the lost scene's lines still shown: $seen", shown <= 2)
    }

    @Test
    fun aRepairThatIsNotCertainStaysRefused() {
        // The second half's lines are another translation's: nothing there meets the film.
        val other = film(430, seed = 77).map { it.copy(startTimeMs = it.startTimeMs + target[370].startTimeMs, endTimeMs = it.endTimeMs + target[370].startTimeMs) }
        val reference = target.take(370) + other
        val fit = sync(reference)!!.copy(confident = true, alignmentScale = 1.0, alignmentInterceptMs = 0.0, cues = same())
        val put = LeXiaAutoSyncCutCheck.check(reference, fit)!!
        assertFalse(put.alignmentSource == LeXiaAutoSyncCutRepair.SOURCE)
    }

    private fun same() = target.map { AutoSyncRetimedCue(it.startTimeMs, it.endTimeMs, it.startTimeMs, it.endTimeMs) }

    @Test
    fun aCutInTheMiddleActIsCaughtToo() {
        // A middle act (lines 300..599) 6 s later: aligned windows on one side are enough.
        val middle: (Int) -> Long = { if (it in 300..599) 6_000L else 0L }
        for (exact in listOf(4, 5)) {
            val reference = reference(exact, middle)
            val fit = sync(reference) ?: continue
            if (!fit.confident) continue
            assertFalse(LeXiaAutoSyncCutCheck.check(reference, fit)!!.confident)
        }
    }

    @Test
    fun aLongFilmWithOneTrueOffsetIsAccepted() {
        val long = film(2_400, seed = 11)
        val shifted = long.map { it.copy(startTimeMs = it.startTimeMs + 2_500, endTimeMs = it.endTimeMs + 2_500) }
        val fit = AutoSyncTimelineRetimer.retime(shifted, long, 1.0, 0.0, discoverAlignment = true)!!
        assertTrue(fit.confident)
        assertSame(fit, LeXiaAutoSyncCutCheck.check(shifted, fit))
    }

    @Test
    fun weakStartsCannotRescueACut() {
        // Two in five shared starts: AutoSync already refuses it; the check keeps it refused.
        for (cut in listOf(cutEarly, cutLate)) {
            val fit = sync(reference(2, cut))!!
            assertFalse(LeXiaAutoSyncCutCheck.check(reference(2, cut), fit)!!.confident)
        }
    }

    @Test
    fun aRealShiftADriftAndAnIsolatedPassageStayAccepted() {
        val cases = listOf<(Int) -> Long>(
            { 0L },
            { 4_000L },
            { -9_500L },
            { maxOf(0L, 6_000L - 12L * it) },
            { if (it in 250..350) 6_000L else 0L },
        )
        var accepted = 0
        for (exact in listOf(3, 4, 5)) for (offset in cases) {
            val reference = reference(exact, offset)
            val fit = sync(reference) ?: continue
            if (!fit.confident) continue
            accepted++
            assertSame(fit, LeXiaAutoSyncCutCheck.check(reference, fit))
        }
        assertTrue("most of these are real syncs", accepted >= 10)
    }

    @Test
    fun frameRateConversionsStayAccepted() {
        for (scale in listOf(25.0 / 23.976, 23.976 / 25.0, 24.0 / 23.976)) {
            val external = target.map { it.copy(startTimeMs = (it.startTimeMs / scale).toLong(), endTimeMs = (it.endTimeMs / scale).toLong()) }
            val fit = sync(target, external)!!
            assertTrue(fit.confident)
            assertSame(fit, LeXiaAutoSyncCutCheck.check(target, fit))
        }
    }

    @Test
    fun aShiftTheLinesAlreadyTookIsAgreement() {
        val reference = reference(5, cutEarly)
        val fit = sync(reference)!!
        val anchored = fit.copy(cues = fit.cues.mapIndexed { i, cue ->
            if (i >= 370) cue else cue.copy(startTimeMs = cue.originalStartTimeMs - 6_000, endTimeMs = cue.originalEndTimeMs - 6_000)
        })
        assertSame(anchored, LeXiaAutoSyncCutCheck.check(reference, anchored))
    }

    @Test
    fun shortSubtitlesAndRefusedFitsAreLeftAlone() {
        val short = target.take(300)
        val fit = AutoSyncTimelineRetimer.retime(short, short, 1.0, 0.0, discoverAlignment = true)!!
        assertSame(fit, LeXiaAutoSyncCutCheck.check(short, fit))
        val refused = fit.copy(confident = false)
        assertSame(refused, LeXiaAutoSyncCutCheck.check(target, refused))
        assertEquals(null, LeXiaAutoSyncCutCheck.check(target, null))
    }

    @Test
    fun unclearWindowsNeedTwoClearRuns() {
        fun c(vararg s: Long?) = LeXiaAutoSyncCutCheck.contradictsGlobalFit(arrayOf(*s))
        // Three on the fit, three 6 s away: a cut. Either order.
        assertTrue(c(0, 0, 0, 6_000, 6_100, 5_900, null, null, null, null, null, null, null))
        assertTrue(c(null, -6_000, -6_000, -6_000, 0, 0, 0, 0, 0, 0, 0, 0, 0))
        // One unclear window straddling the cut is allowed; two are not.
        assertTrue(c(0, 0, 0, null, 6_000, 6_000, 6_000, 0, 0, 0, 0, 0, 0))
        assertFalse(c(0, 0, 0, null, null, 6_000, 6_000, 6_000, null, null, null, null, null))
        // Too few far windows, a near miss, a ramp, a spread too wide: not a cut.
        assertFalse(c(0, 0, 0, 6_000, 6_000, 0, 0, 0, 0, 0, 0, 0, 0))
        assertFalse(c(0, 0, 0, 4_000, 4_000, 4_000, 0, 0, 0, 0, 0, 0, 0))
        assertFalse(c(0, 0, 0, 2_000, 4_000, 6_000, 8_000, 10_000, 12_000, 14_000, 16_000, 18_000, 20_000))
        assertFalse(c(0, 0, 0, 5_000, 7_500, 5_000, 0, 0, 0, 0, 0, 0, 0))
        // All unclear: nothing to say.
        assertFalse(c(null, null, null, null, null, null, null, null, null, null, null, null, null))
    }

    @Test
    fun aCancelledSyncStopsInsideTheCheck() {
        val reference = reference(5, cutEarly)
        val fit = sync(reference)!!
        var asked = 0
        try {
            LeXiaAutoSyncCutCheck.check(reference, fit) { if (++asked == 3) throw CancellationException("closed") }
            fail("a cancelled check must not finish")
        } catch (_: CancellationException) {
        }
        assertEquals(3, asked)
    }

    @Test
    fun theCheckCostsLittleNextToTheSync() {
        val big = film(2_000, seed = 5)
        val fit = AutoSyncTimelineRetimer.retime(big, big, 1.0, 0.0, discoverAlignment = true)!!
        var asked = 0
        repeat(5) { LeXiaAutoSyncCutCheck.check(big, fit) } // warm up
        val t0 = System.nanoTime()
        repeat(50) { LeXiaAutoSyncCutCheck.check(big, fit) { asked++ } }
        val perCheckMs = (System.nanoTime() - t0) / 50 / 1_000_000.0
        // 13 windows of at most 80 lines, asked about cancelling every 32 lines.
        assertTrue(asked / 50 in 13..13 * 4)
        assertTrue("check $perCheckMs ms", perCheckMs < 50.0)
    }
}
