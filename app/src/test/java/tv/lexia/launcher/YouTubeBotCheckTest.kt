package tv.lexia.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 20 Aralık 2026: YouTube answers "sign in to confirm you're not a bot" to every app; such an
 * answer gives no source. The end screen ("SUBSCRIBE") tells where a trailer should end.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class YouTubeBotCheckTest {

    @Test
    fun aBotCheckGivesNoSource() {
        val answer = JSONObject("""{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Bot olmadığınızı doğrulamak için oturum açın"}}""")
        assertNull(YouTubeStreams.pick(answer, "ua", 1080, { true }))
    }

    @Test
    fun theEndScreenIsWhereTheTrailerEnds() {
        val answer = JSONObject("""{"videoDetails":{"lengthSeconds":"155"},"endscreen":{"endscreenRenderer":{"startMs":"142000"}}}""")
        assertEquals(142_000L, YouTubeStreams.endScreenAt(answer))
    }

    @Test
    fun aLongOrEarlyEndScreenIsIgnored() {
        // Half a minute or more of "end screen" is the trailer itself, not a card after it.
        val long = JSONObject("""{"videoDetails":{"lengthSeconds":"155"},"endscreen":{"endscreenRenderer":{"startMs":"100000"}}}""")
        assertEquals(0L, YouTubeStreams.endScreenAt(long))
        assertEquals(0L, YouTubeStreams.endScreenAt(JSONObject("{}")))
    }

    // The asking rounds as YouTubeStreams.find runs them: [rounds] is what each round gets
    // (answered, refused, source); a stale visitor id is refreshed before a block is believed.
    private class Run(vararg val rounds: Triple<Int, Int, TrailerSource?>, val visitor: Boolean = true) {
        var asked = 0
        var refreshed = 0
        var blocked = false
        fun go(): TrailerSource? = YouTubeStreams.askTwice(
            ask = { count ->
                val (answered, refused, source) = rounds[asked++]
                count[0] = answered
                count[1] = refused
                source
            },
            refresh = { refreshed++ },
            haveVisitor = { visitor },
            block = { blocked = true }
        )
    }

    private val found = TrailerSource("https://v", null, false, "ua", emptyList(), 1080)

    @Test
    fun aBotCheckIsBelievedOnlyAfterAFreshVisitorIsRefusedToo() {
        val run = Run(Triple(4, 4, null), Triple(4, 4, null))
        assertEquals(null, run.go())
        assertEquals(1, run.refreshed)
        assertEquals(2, run.asked)
        assertTrue(run.blocked)
    }

    @Test
    fun aStaleVisitorIsNoBlock() {
        // Every app said "sign in"; with a new visitor id one answers: no block, the source plays.
        val run = Run(Triple(4, 4, null), Triple(4, 3, found))
        assertSame(found, run.go())
        assertEquals(1, run.refreshed)
        assertFalse(run.blocked)
    }

    @Test
    fun aRefusalIsRetriedEvenWithoutAVisitorId() {
        val run = Run(Triple(3, 3, null), Triple(3, 3, null), visitor = false)
        run.go()
        assertEquals(1, run.refreshed)
        assertTrue(run.blocked)
    }

    @Test
    fun noSourceForOtherReasonsIsNoBlock() {
        // Some apps answered without the bot check (no playable format): not YouTube's block.
        val run = Run(Triple(4, 1, null), Triple(4, 4, null))
        run.go()
        assertFalse(run.blocked)
        // And nothing answered at all (offline): no block either, no second round without a visitor id.
        val offline = Run(Triple(0, 0, null), visitor = false)
        offline.go()
        assertEquals(0, offline.refreshed)
        assertFalse(offline.blocked)
    }

    @Test
    fun aSourceAtOnceAsksNothingMore() {
        val run = Run(Triple(4, 0, found))
        assertSame(found, run.go())
        assertEquals(0, run.refreshed)
        assertEquals(1, run.asked)
    }

    @Test
    fun onlyTheBotCheckCountsAsABlock() {
        fun status(json: String) = JSONObject(json)
        assertTrue(YouTubeStreams.botCheck(status("""{"status":"LOGIN_REQUIRED","reason":"Bot olmadığınızı doğrulamak için oturum açın"}""")))
        assertTrue(YouTubeStreams.botCheck(status("""{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm you’re not a bot"}""")))
        assertTrue("no reason given: still taken as the check", YouTubeStreams.botCheck(status("""{"status":"LOGIN_REQUIRED"}""")))
        // The video's own reasons: an age limit, a private video. Not a block of every trailer.
        assertFalse(YouTubeStreams.botCheck(status("""{"status":"LOGIN_REQUIRED","reason":"Yaşınızı onaylamak için oturum açın"}""")))
        assertFalse(YouTubeStreams.botCheck(status("""{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm your age"}""")))
        assertFalse(YouTubeStreams.botCheck(status("""{"status":"LOGIN_REQUIRED","reason":"Bu video gizli","messages":["Bu video gizli"]}""")))
        assertFalse(YouTubeStreams.botCheck(status("""{"status":"LOGIN_REQUIRED","reason":"Video unavailable","messages":["This video is private"]}""")))
        assertFalse(YouTubeStreams.botCheck(status("""{"status":"UNPLAYABLE","reason":"Bot"}""")))
        assertFalse(YouTubeStreams.botCheck(null))
    }
}
