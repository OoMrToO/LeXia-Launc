package tv.lexia.launcher

import com.nuvio.tv.LeXiaRescue
import com.nuvio.tv.LeXiaRescue.Need
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Oynatma kurtarma ([LeXiaRescue]): when the player looks for another source, and when it never
 * does; telling the connection from the source; the film/dizi record of a site; the sound a TV can
 * play. Plain clocks, no TV.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackRescueTest {
    private var now = 0L
    private val policy = LeXiaRescue.Policy { now }
    private var pos = 0L

    /** [ms] of the player in one state, a tick a second (as the player feeds it). */
    private fun run(ms: Long, buffering: Boolean = false, paused: Boolean = false, online: Boolean = true, broken: Boolean = false): Need {
        var last = Need.NOTHING
        val end = now + ms
        while (now < end) {
            now += 1_000
            if (!buffering && !paused) pos += 1_000
            last = policy.on(paused, buffering, pos, online, broken)
            if (last != Need.NOTHING) return last
        }
        return last
    }

    private fun start() { run(1_000, buffering = true); run(30_000) }

    @Test fun oneShortStallIsNotEnough() {
        start()
        assertEquals(Need.NOTHING, run(5_000, buffering = true))
        assertEquals(Need.NOTHING, run(60_000))
    }

    @Test fun oneLongStallIsEnough() {
        start()
        assertEquals(Need.RESCUE, run(20_000, buffering = true))
    }

    @Test fun stallsThatKeepComingBackAreEnough() {
        start()
        assertEquals(Need.NOTHING, run(3_000, buffering = true))
        run(20_000)
        assertEquals(Need.NOTHING, run(3_000, buffering = true))
        run(20_000)
        assertEquals(Need.RESCUE, run(3_000, buffering = true))
    }

    @Test fun theFirstLoadingIsNotAStall() {
        assertEquals(Need.NOTHING, run(40_000, buffering = true))
    }

    @Test fun neverWhilePaused() {
        start()
        assertEquals(Need.NOTHING, run(120_000, buffering = true, paused = true))
        assertEquals(Need.NOTHING, run(120_000, paused = true))
    }

    @Test fun loadingAfterAJumpIsTheJumps() {
        start()
        policy.seeked()
        assertEquals(Need.NOTHING, run(3_000, buffering = true))
        run(10_000)
        policy.seeked()
        assertEquals(Need.NOTHING, run(3_000, buffering = true))
    }

    @Test fun offlineIsNotTheSourcesFault() {
        start()
        assertEquals(Need.OFFLINE, run(20_000, buffering = true, online = false))
    }

    @Test fun theViewersChoiceIsOnlyAdvised() {
        start()
        policy.chosenByHand()
        assertEquals(Need.ADVISE, run(20_000, buffering = true))
    }

    @Test fun aFrozenPictureIsFound() {
        start()
        // It says it plays, nothing loads, and the minute stands still.
        var last = Need.NOTHING
        repeat(15) {
            now += 1_000
            last = policy.on(false, false, pos, true)
            if (last != Need.NOTHING) return@repeat
        }
        assertEquals(Need.RESCUE, last)
    }

    @Test fun aBrokenSourceIsRescuedAtOnce() {
        start()
        assertEquals(Need.RESCUE, run(2_000, broken = true))
    }

    @Test fun neverALoop() {
        start()
        var rescues = 0
        // Hours of a line that stalls for ever: a few switches, rested apart, then no more.
        repeat(600) {
            if (run(20_000, buffering = true) == Need.RESCUE) {
                rescues++
                policy.switched()
                run(1_000, buffering = true)
                run(5_000)
            }
        }
        assertEquals(LeXiaRescue.MAX_SWITCHES, rescues)
        assertTrue(policy.givenUp)
    }

    @Test fun aNewSourceGetsRestBeforeItIsJudged() {
        start()
        assertEquals(Need.RESCUE, run(20_000, buffering = true))
        policy.switched()
        run(2_000, buffering = true)
        run(5_000)
        assertEquals(Need.NOTHING, run(30_000, buffering = true))
    }

    @Test fun anotherEpisodeStartsAFreshCount() {
        start()
        repeat(LeXiaRescue.MAX_SWITCHES) { policy.switched() }
        assertTrue(policy.givenUp)
        policy.newTitle(keepManual = false)
        start()
        assertEquals(Need.RESCUE, run(20_000, buffering = true))
    }

    @Test fun connectionOrSource() {
        fun p(ok: Boolean, refused: Boolean = false, rate: Long = 0L) = LeXiaRescue.Probe(ok, refused, rate, 500L)
        assertEquals(LeXiaRescue.Verdict.NETWORK, LeXiaRescue.diagnose(false, listOf(p(true, rate = 5_000_000))))
        // Another source reads fast: the one playing is at fault.
        assertEquals(LeXiaRescue.Verdict.SOURCE, LeXiaRescue.diagnose(true, listOf(p(false, refused = true), p(true, rate = 3_000_000))))
        // Every source reads slowly or times out: the line.
        assertEquals(LeXiaRescue.Verdict.NETWORK, LeXiaRescue.diagnose(true, listOf(p(true, rate = 100_000), p(false))))
        // Every candidate refuses: no better source.
        assertEquals(LeXiaRescue.Verdict.NONE, LeXiaRescue.diagnose(true, listOf(p(false, refused = true), p(false, refused = true))))
        // A playlist answered quickly: good.
        assertEquals(LeXiaRescue.Verdict.SOURCE, LeXiaRescue.diagnose(true, listOf(p(true, rate = 0L))))
    }

    @Test fun kindRecordFadesAndDecidesPlainly() {
        val day = 24L * 60 * 60 * 1000
        val row = JSONArray().put(4.0).put(0.0).put(0L)
        assertEquals(1, SourceMemory.kindFit(SourceMemory.decayed(row, 0L), SourceMemory.KIND_MIN_WEIGHT))
        // Two months later it weighs a quarter: under the threshold, nothing is decided by it.
        assertEquals(0, SourceMemory.kindFit(SourceMemory.decayed(row, 60 * day), SourceMemory.KIND_MIN_WEIGHT))
        val bad = JSONArray().put(1.0).put(3.0).put(0L)
        assertEquals(-1, SourceMemory.kindFit(SourceMemory.decayed(bad, 0L), SourceMemory.KIND_MIN_WEIGHT))
        // The same record gives the same answer.
        assertEquals(
            SourceMemory.kindFit(SourceMemory.decayed(bad, 5 * day), SourceMemory.KIND_MIN_WEIGHT),
            SourceMemory.kindFit(SourceMemory.decayed(bad, 5 * day), SourceMemory.KIND_MIN_WEIGHT)
        )
    }

    @Test fun soundThisTvCannotPlayGoesDown() {
        val noDts = TvAbility.Sound(setOf("ac3", "eac3"), emptySet(), "")
        val tv = TvAbility.Ability(1080, false, false, false, false, true, false, noDts)
        val dts = StreamTags.of("1080p BluRay DTS 5.1")
        val dd = StreamTags.of("1080p BluRay DDP5.1")
        assertEquals("dts", dts.soundKind)
        assertTrue(dts.troubleOn(tv).isNotEmpty())
        assertFalse(dd.troubleOn(tv).isNotEmpty())
        assertTrue(dd.score(tv, false) > dts.score(tv, false))
        // Sent out as is over HDMI: it plays.
        val passTv = TvAbility.Ability(1080, false, false, false, false, true, false, TvAbility.Sound(emptySet(), setOf("dts"), "HDMI eARC"))
        assertEquals("", dts.troubleOn(passTv))
        // Nothing read: nothing ruled out.
        val unknown = TvAbility.Ability(1080, false, false, false, false, true, false)
        assertEquals("", dts.troubleOn(unknown))
    }
}
