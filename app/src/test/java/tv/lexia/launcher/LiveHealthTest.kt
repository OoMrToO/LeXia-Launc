package tv.lexia.launcher

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Each source's record: the reliable one first, a failing one behind, a passing fault forgiven. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiveHealthTest {

    private var clock = 1_000_000_000L
    private fun health() = LiveHealth { clock }

    @Test fun nothingKnownIsNeutral() {
        val h = health()
        assertEquals(0.0, h.score("p:1", "Abonelik"), 0.0001)
        assertFalse(h.resting("p:1", "Abonelik"))
    }

    @Test fun aSourceThatOpensFastAndPlaysIsAheadOfOneThatStalls() {
        val h = health()
        h.note("p:1", "Abonelik", LiveHealth.Event.OPENED, 800)
        h.note("p:1", "Kool Türkiye", LiveHealth.Event.OPENED, 3_500)
        repeat(4) { h.note("p:1", "Kool Türkiye", LiveHealth.Event.REBUFFER, 2_500) }
        assertTrue(h.score("p:1", "Abonelik") > h.score("p:1", "Kool Türkiye"))
        val r = h.record("p:1", "Kool Türkiye")!!
        assertEquals(1, r.opens)
        assertEquals(4.0, r.rebuffers, 0.0001)
        assertEquals(10_000.0, r.rebufferMs, 0.0001)
        assertEquals(clock, r.lastOk)
    }

    @Test fun nothingIsCountedWithNoNetwork() {
        val h = health()
        repeat(5) { h.note("p:1", "Abonelik", LiveHealth.Event.FAILED, netUp = false) }
        repeat(5) { h.note("p:1", "Abonelik", LiveHealth.Event.REBUFFER, 9_000, netUp = false) }
        assertEquals(0.0, h.score("p:1", "Abonelik"), 0.0001)
        assertFalse(h.resting("p:1", "Abonelik"))
    }

    @Test fun aFailureMendedSoonAfterIsForgiven() {
        val h = health()
        h.note("p:1", "Abonelik", LiveHealth.Event.OPENED, 1_000)
        val before = h.score("p:1", "Abonelik")
        h.note("p:1", "Abonelik", LiveHealth.Event.STOPPED)
        assertTrue(h.score("p:1", "Abonelik") < before)
        clock += 40_000L
        h.note("p:1", "Abonelik", LiveHealth.Event.OPENED, 1_000)
        assertEquals(0.0, h.record("p:1", "Abonelik")!!.stops, 0.0001)
    }

    @Test fun manySourcesFailingTogetherIsTheNetworkNotTheSource() {
        val h = health()
        h.note("p:1", "Abonelik", LiveHealth.Event.FAILED)
        clock += 5_000L
        h.note("p:1", "Kool Türkiye", LiveHealth.Event.FAILED)
        clock += 5_000L
        h.note("p:1", "Kool Türkiye", LiveHealth.Event.FAILED)
        // Counted at half, and never rested for it.
        assertEquals(1.0, h.record("p:1", "Kool Türkiye")!!.fails, 0.01)
        assertFalse(h.resting("p:1", "Kool Türkiye"))
    }

    @Test fun aSourceThatFailsAgainAndAgainRestsUntilItWorks() {
        val h = health()
        h.note("p:1", "Kool Türkiye", LiveHealth.Event.FAILED)
        assertFalse("one failure is not enough", h.resting("p:1", "Kool Türkiye"))
        clock += 60_000L
        h.note("p:1", "Kool Türkiye", LiveHealth.Event.FAILED)
        assertTrue(h.resting("p:1", "Kool Türkiye"))
        clock += LiveHealth.REST_MS + 1
        assertFalse("the rest ends", h.resting("p:1", "Kool Türkiye"))
        h.note("p:1", "Kool Türkiye", LiveHealth.Event.FAILED)
        assertTrue("a third failure rests it longer", h.resting("p:1", "Kool Türkiye"))
        h.note("p:1", "Kool Türkiye", LiveHealth.Event.OPENED, 1_200)
        assertFalse("a success ends it at once", h.resting("p:1", "Kool Türkiye"))
    }

    @Test fun oneDeadChannelDoesNotRestTheWholeSource() {
        val h = health()
        h.note("p:1", "Kool Türkiye", LiveHealth.Event.FAILED)
        clock += 60_000L
        h.note("p:1", "Kool Türkiye", LiveHealth.Event.FAILED)
        assertTrue(h.resting("p:1", "Kool Türkiye"))
        assertFalse("another channel of the source is still tried first", h.resting("p:2", "Kool Türkiye"))
    }

    @Test fun anOldBadDayFades() {
        val h = health()
        repeat(4) { h.note("p:1", "Abonelik", LiveHealth.Event.STOPPED); clock += 120_000L }
        val bad = h.score("p:1", "Abonelik")
        clock += 3 * LiveHealth.HALF_LIFE_MS
        assertTrue(h.score("p:1", "Abonelik") > bad / 4)
    }

    @Test fun switchesAreRecorded() {
        val h = health()
        h.note("p:1", "Kool Türkiye", LiveHealth.Event.SWAP_OK)
        h.note("p:1", "Başka", LiveHealth.Event.SWAP_FAIL)
        assertTrue(h.score("p:1", "Kool Türkiye") > h.score("p:1", "Başka"))
        assertEquals(1.0, h.record("p:1", "Kool Türkiye")!!.swapOk, 0.01)
    }

    @Test fun theRecordIsKeptAcrossRestarts() {
        val h = health()
        h.note("p:1", "Abonelik", LiveHealth.Event.OPENED, 900)
        h.note("p:1", "Kool Türkiye", LiveHealth.Event.REBUFFER, 3_000)
        assertTrue(h.changed)
        val json = h.toJson()
        assertFalse(h.changed)
        val again = health()
        again.read(json)
        assertEquals(h.score("p:1", "Abonelik"), again.score("p:1", "Abonelik"), 0.0001)
        assertEquals(3_000.0, again.record("p:1", "Kool Türkiye")!!.rebufferMs, 0.0001)
        // A broken record starts afresh.
        again.read("{nope")
        assertEquals(0.0, again.score("p:1", "Abonelik"), 0.0001)
    }
}
