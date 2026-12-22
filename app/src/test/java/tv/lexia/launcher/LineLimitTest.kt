package tv.lexia.launcher

import com.nuvio.tv.LeXiaFourK
import com.nuvio.tv.LeXiaLineLimit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A site that refuses more pieces at once goes back to the usual number; nothing waits for ever. */
class LineLimitTest {
    private fun server(answer: (RecordedRequest) -> MockResponse) = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer(request)
        }
        start()
    }

    private fun client() = OkHttpClient.Builder().addInterceptor(LeXiaLineLimit()).build()
    private fun OkHttpClient.ask(s: MockWebServer, path: String): Response =
        newCall(Request.Builder().url(s.url(path)).build()).execute()
    private fun MockWebServer.site() = "$hostName:$port"

    @Test fun aRefusedPieceWaitsForAPlace() {
        val s = server { MockResponse().setResponseCode(if (it.path == "/no") 403 else 200).setBody("film") }
        try {
            val c = client()
            val open = List(3) { c.ask(s, "/yes") }
            c.ask(s, "/no").use { assertEquals(403, it.code) }
            assertTrue(LeXiaLineLimit.isLimited(s.site()))
            var got = ""
            val next = thread { got = c.ask(s, "/yes").use { it.body!!.string() } }
            next.join(500)
            assertTrue("it waits while three are open", next.isAlive)
            open[0].close()
            next.join(3_000)
            assertFalse(next.isAlive)
            assertEquals("film", got)
            open.forEach { it.close() }
        } finally {
            s.shutdown()
        }
    }

    @Test fun aRefusalWithTheUsualNumberOpenChangesNothing() {
        val s = server { MockResponse().setResponseCode(if (it.path == "/no") 403 else 200).setBody("film") }
        try {
            val c = client()
            val open = List(2) { c.ask(s, "/yes") }
            c.ask(s, "/no").close()
            assertFalse(LeXiaLineLimit.isLimited(s.site()))
            open.forEach { it.close() }
        } finally {
            s.shutdown()
        }
    }

    @Test fun theWaitEndsWhenTheFilmIsLeft() {
        val s = server { MockResponse().setResponseCode(if (it.path == "/no") 403 else 200).setBody("film") }
        try {
            val c = client()
            val open = List(3) { c.ask(s, "/yes") }
            c.ask(s, "/no").close()
            val call = c.newCall(Request.Builder().url(s.url("/yes")).build())
            var failed = false
            val t = thread { try { call.execute().close() } catch (_: java.io.IOException) { failed = true } }
            TimeUnit.MILLISECONDS.sleep(300)
            call.cancel()
            t.join(2_000)
            assertFalse(t.isAlive)
            assertTrue(failed)
            open.forEach { it.close() }
        } finally {
            s.shutdown()
        }
    }

    private fun mode(id: Int, w: Int, h: Int, rate: Float) = LeXiaFourK.Mode(id, w, h, rate)

    @Test fun theScreenGoesTo4kOnlyWithTheSameRate() {
        val hd24 = mode(1, 1920, 1080, 23.976f)
        val modes = listOf(hd24, mode(2, 1920, 1080, 60f), mode(3, 3840, 2160, 60f), mode(4, 3840, 2160, 24f), mode(5, 3840, 2160, 23.976f), mode(6, 4096, 2160, 23.976f))
        assertEquals(5, LeXiaFourK.screenMode(modes, hd24)?.id)
        assertNull("already in 4K", LeXiaFourK.screenMode(modes, modes[2]))
        assertNull("no 4K at this rate", LeXiaFourK.screenMode(modes.take(4), hd24))
    }

    @Test fun whatCountsAs4k() {
        assertTrue(LeXiaFourK.isFourK(3840, 1600))
        assertTrue(LeXiaFourK.isFourK(2880, 2160))
        assertFalse(LeXiaFourK.isFourK(1920, 1080))
        assertFalse(LeXiaFourK.isFourK(2560, 1440))
        // The larger number of connections holds less memory than the usual ones (pieces kept: one more, and two spare).
        assertTrue((LeXiaFourK.LINES + 3) * LeXiaFourK.PIECE_KB < (LeXiaFourK.USUAL_LINES + 3) * LeXiaFourK.USUAL_PIECE_KB)
    }
}
