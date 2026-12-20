package tv.lexia.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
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
}
