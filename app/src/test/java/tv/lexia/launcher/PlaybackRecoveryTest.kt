package tv.lexia.launcher

import com.nuvio.tv.LeXiaRescue
import com.nuvio.tv.LeXiaRescue.Need
import com.nuvio.tv.LeXiaStalls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source rescue against busy servers (429, 5xx, Retry-After), a slow line, long loading, and
 * pause/seek: what is never taken for a dead link or a bad source. Plain clocks, no TV.
 */
class PlaybackRecoveryTest {
    private fun probe(ok: Boolean, refused: Boolean = false, rate: Long = 0L, busy: Boolean = false, wait: Long = 0L) =
        LeXiaRescue.Probe(ok, refused, rate, 500L, busy, wait)

    /** 4. 429 and 5xx are "busy, ask later"; 403, 404, 410 are a dead link. */
    @Test fun busyIsNotDead() {
        listOf(408, 425, 429, 500, 502, 503, 504, 520).forEach { assertTrue("$it is busy", LeXiaRescue.busyStatus(it)) }
        listOf(400, 401, 403, 404, 410, 451, 501, 505).forEach { assertFalse("$it is not busy", LeXiaRescue.busyStatus(it)) }
    }

    @Test fun retryAfterIsRead() {
        assertEquals(120_000L, LeXiaRescue.retryAfterMs("120"))
        assertEquals(0L, LeXiaRescue.retryAfterMs(null))
        assertEquals(0L, LeXiaRescue.retryAfterMs("soon"))
        assertEquals(0L, LeXiaRescue.retryAfterMs("-5"))
        // An HTTP date 90 seconds from "now".
        val now = 1_766_000_000_000L
        val f = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US)
        f.timeZone = java.util.TimeZone.getTimeZone("GMT")
        assertEquals(90_000L, LeXiaRescue.retryAfterMs(f.format(java.util.Date(now + 90_000L)), now))
        // A wrong or huge wait cannot stop rescue for good.
        assertEquals(LeXiaRescue.MAX_RETRY_AFTER_MS, LeXiaRescue.retryAfterMs("999999"))
    }

    /** Busy servers are not a slow line: the viewer is not told "internet yavaşladı" for them. */
    @Test fun busyServersAreNotASlowLine() {
        assertEquals(LeXiaRescue.Verdict.NONE, LeXiaRescue.diagnose(true, listOf(probe(false, busy = true), probe(false, busy = true))))
        assertEquals(LeXiaRescue.Verdict.SOURCE, LeXiaRescue.diagnose(true, listOf(probe(false, busy = true), probe(true, rate = 2_000_000))))
        // A slow line is still found when every candidate really read slowly.
        assertEquals(LeXiaRescue.Verdict.NETWORK, LeXiaRescue.diagnose(true, listOf(probe(true, rate = 100_000), probe(false))))
        // Offline stays offline whatever the servers said.
        assertEquals(LeXiaRescue.Verdict.NETWORK, LeXiaRescue.diagnose(false, listOf(probe(false, busy = true))))
    }

    @Test fun restRespectsRetryAfter() {
        assertEquals(LeXiaRescue.REST_MS, LeXiaRescue.restAfter(emptyList()))
        assertEquals(LeXiaRescue.REST_MS, LeXiaRescue.restAfter(listOf(probe(false, busy = true, wait = 30_000L))))
        assertEquals(8 * 60_000L, LeXiaRescue.restAfter(listOf(probe(false, busy = true, wait = 8 * 60_000L))))
    }

    /** 5. A long load after the film started is found once (12 s), and a slow start is not. */
    @Test fun longLoadingIsFoundButNotTheStart() {
        var now = 0L
        val policy = LeXiaRescue.Policy { now }
        var pos = 0L
        fun tick(buffering: Boolean, paused: Boolean = false): Need {
            now += 1_000
            if (!buffering && !paused) pos += 1_000
            return policy.on(paused, buffering, pos, true)
        }
        // A 40-second first load is not a stall (the start clock handles that).
        repeat(40) { assertEquals(Need.NOTHING, tick(buffering = true)) }
        repeat(30) { tick(buffering = false) }
        var need = Need.NOTHING
        var waited = 0
        while (need == Need.NOTHING && waited < 30) { need = tick(buffering = true); waited++ }
        assertEquals(Need.RESCUE, need)
        assertTrue("found after about 12 s, was $waited", waited in 12..14)
    }

    /** 7. Paused for a long time, then resumed: no rescue, and the paused minutes are not a stall. */
    @Test fun pauseAndResumeAreNotProblems() {
        var now = 0L
        val policy = LeXiaRescue.Policy { now }
        val stalls = LeXiaStalls { now }
        var pos = 0L
        fun tick(playing: Boolean, buffering: Boolean, paused: Boolean): Need {
            now += 1_000
            if (playing && !buffering) pos += 1_000
            stalls.on("https://a/film.mkv", playing && !paused, buffering, seeking = false, paused = paused)
            return policy.on(paused, buffering, pos, true)
        }
        repeat(30) { tick(playing = true, buffering = false, paused = false) }
        // Ten minutes paused, the minute standing still (not "frozen", not a stall).
        repeat(600) { assertEquals(Need.NOTHING, tick(playing = false, buffering = false, paused = true)) }
        // Paused and the player drops its buffer meanwhile: still nothing.
        repeat(20) { assertEquals(Need.NOTHING, tick(playing = false, buffering = true, paused = true)) }
        repeat(30) { assertEquals(Need.NOTHING, tick(playing = true, buffering = false, paused = false)) }
        stalls.close(now)
        assertEquals(0, stalls.stalls)
        // 60 one-second ticks of play; the first tick of each run only starts the clock.
        assertEquals(59_000L, stalls.playedMs)
    }

    /** 7. A jump's loading is the jump's: neither rescue nor a stall. */
    @Test fun seekLoadingIsTheSeeks() {
        var now = 0L
        val policy = LeXiaRescue.Policy { now }
        val stalls = LeXiaStalls { now }
        var pos = 0L
        repeat(30) { now += 1_000; pos += 1_000; stalls.on("u", true, false, false); policy.on(false, false, pos, true) }
        policy.seeked(); stalls.seeked()
        pos += 600_000L
        repeat(3) { now += 1_000; stalls.on("u", false, true, false); assertEquals(Need.NOTHING, policy.on(false, true, pos, true)) }
        repeat(10) { now += 1_000; pos += 1_000; stalls.on("u", true, false, false); policy.on(false, false, pos, true) }
        stalls.close(now)
        assertEquals(0, stalls.stalls)
    }
}
