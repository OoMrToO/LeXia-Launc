package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaStalls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Süreli ceza and takılma hafızası: a site that keeps failing sits out for a while and is tried
 * again after; a play that keeps stopping counts against the site only when the other sites
 * played well at the time (otherwise it was the connection).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SourcePenaltyTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour

    @Test
    fun twoFailuresInARowGiveATimeOutThatEnds() {
        val m = SourceMemory(app)
        val t = 1_000_000_000_000L
        m.failed("Site", t)
        assertFalse("one failure: no time out", m.penalized("Site", t))
        m.failed("Site", t + min)
        assertTrue(m.penalized("Site", t + 2 * min))
        assertFalse("tried again once it is over", m.penalized("Site", t + min + SourceMemory.PENALTY_MS + 1))
        // Again two in a row: twice as long.
        m.failed("Site", t + 2 * hour)
        m.failed("Site", t + 2 * hour + min)
        assertTrue(m.penalized("Site", t + 2 * hour + min + SourceMemory.PENALTY_MS + 1))
        assertFalse(m.penalized("Site", t + 2 * hour + min + 2 * SourceMemory.PENALTY_MS + 1))
        // Another site is not touched.
        assertFalse(m.penalized("Başka", t + 2 * hour + 2 * min))
    }

    @Test
    fun playingForgivesTheTimeOut() {
        val m = SourceMemory(app)
        val now = System.currentTimeMillis()
        m.failed("Site", now)
        m.failed("Site", now)
        assertTrue(m.penalized("Site"))
        m.played("Site")
        assertFalse(m.penalized("Site"))
        // The failures in a row start again from nothing: one more is not a time out.
        m.failed("Site", now)
        assertFalse(m.penalized("Site"))
    }

    @Test
    fun theTimeOutsGrowUpToADay() {
        assertEquals(SourceMemory.PENALTY_MS, SourceMemory.penaltyFor(1))
        assertEquals(2 * SourceMemory.PENALTY_MS, SourceMemory.penaltyFor(2))
        assertEquals(SourceMemory.MAX_PENALTY_MS, SourceMemory.penaltyFor(8))
    }

    @Test
    fun sikAcilmiyorEndsAWeekAfterTheLastFailure() {
        val m = SourceMemory(app)
        val t = System.currentTimeMillis()
        repeat(4) { m.failed("Kötü", t) }
        assertTrue(m.unreliable("Kötü", t + day))
        assertFalse(m.unreliable("Kötü", t + SourceMemory.FORGIVE_MS + 1))
    }

    @Test
    fun aPlayThatKeepsStoppingCountsAgainstTheSiteWhenOthersPlayedWell() {
        val m = SourceMemory(app)
        val t = System.currentTimeMillis()
        // Another site played an hour without stopping just before.
        assertFalse(m.playback("İyi", hour, 0, 0L, t - 30 * min))
        // This one stopped 10 times in 20 minutes: its fault.
        assertTrue(m.playback("Kötü", 20 * min, 10, 3 * min, t))
        assertTrue(m.playback("Kötü", 20 * min, 10, 3 * min, t + min))
        assertTrue(m.penalized("Kötü", t + 2 * min))
        assertFalse(m.penalized("İyi", t + 2 * min))
    }

    @Test
    fun whenEverySiteStopsItIsTheConnection() {
        val m = SourceMemory(app)
        val t = System.currentTimeMillis()
        // A bad evening: the other site stopped just as much.
        m.playback("Diğer", 30 * min, 12, 4 * min, t - 20 * min)
        assertFalse(m.playback("Site", 20 * min, 10, 3 * min, t))
        assertFalse(m.playback("Site", 20 * min, 10, 3 * min, t + min))
        assertFalse(m.penalized("Site", t + 2 * min))
    }

    @Test
    fun steadyAndShakyAreAgainstTheOtherSites() {
        val m = SourceMemory(app)
        val t = System.currentTimeMillis() - 10 * day
        m.playback("Sakin", 2 * hour, 0, 0L, t)
        assertTrue(m.steady("Sakin"))
        assertFalse(m.shaky("Sakin"))
        m.playback("Titrek", hour, 6, 2 * min, t + day)
        assertTrue(m.shaky("Titrek"))
        assertFalse(m.steady("Titrek"))
        // Too little watched to say.
        m.playback("Yeni", 5 * min, 3, min, t + 2 * day)
        assertFalse(m.shaky("Yeni"))
        assertFalse(m.steady("Yeni"))
        // Against others stopping as often, 5 an hour is not shaky; with nothing to compare, only very often is.
        assertFalse(SourceMemory.shaky(5.0, 4.0))
        assertTrue(SourceMemory.shaky(5.0, 1.0))
        assertFalse(SourceMemory.shaky(5.0, null))
        assertTrue(SourceMemory.shaky(7.0, null))
    }

    @Test
    fun aShortPlaySaysNothing() {
        val m = SourceMemory(app)
        assertFalse(m.playback("Site", 30_000L, 5, 20_000L))
        assertEquals(null, m.stallsPerHour("Site"))
    }

    // ---------- What the player counts (LeXiaStalls) ----------

    private class Clock(var now: Long = 0L)

    @Test
    fun theFirstLoadingAShortWaitAndASeekAreNotStalls() {
        val c = Clock()
        val s = LeXiaStalls { c.now }
        s.on("u", playing = false, buffering = true, seeking = false) // opening
        c.now = 8_000
        s.on("u", playing = true, buffering = false, seeking = false)
        c.now = 60_000
        s.on("u", playing = false, buffering = true, seeking = false) // a short wait
        c.now = 60_500
        s.on("u", playing = true, buffering = false, seeking = false)
        c.now = 120_000
        s.seeked()
        s.on("u", playing = false, buffering = true, seeking = true) // loading after a jump
        c.now = 125_000
        s.on("u", playing = true, buffering = false, seeking = false)
        assertEquals(0, s.stalls)
        c.now = 300_000
        s.close()
        assertEquals(300_000 - 8_000 - 500 - 5_000L, s.playedMs)
    }

    @Test
    fun aRealStopIsCountedAndSoIsOneGivenUpOn() {
        val c = Clock()
        val s = LeXiaStalls { c.now }
        s.on("u", playing = true, buffering = false, seeking = false)
        c.now = 60_000
        s.on("u", playing = false, buffering = true, seeking = false)
        c.now = 65_000
        s.on("u", playing = true, buffering = false, seeking = false)
        c.now = 90_000
        s.on("u", playing = false, buffering = true, seeking = false)
        c.now = 100_000
        s.close() // the viewer left while it was loading
        assertEquals(2, s.stalls)
        assertEquals(15_000L, s.stallMs)
        assertEquals(85_000L, s.playedMs)
    }

    @Test
    fun anotherSourceInThePlayerIsNotMeasured() {
        val c = Clock()
        val s = LeXiaStalls { c.now }
        s.on("a", playing = true, buffering = false, seeking = false)
        c.now = 60_000
        s.on("b", playing = false, buffering = true, seeking = false)
        c.now = 90_000
        s.on("b", playing = true, buffering = false, seeking = false)
        c.now = 200_000
        s.close()
        assertEquals(0, s.stalls)
        assertEquals(60_000L, s.playedMs)
    }
}
