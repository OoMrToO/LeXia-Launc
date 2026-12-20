package tv.lexia.launcher

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A source that refuses a browser User-Agent (Nuvio upstream 64bd09ada, taken 20 Aralık): the
 * player's own client asks again with a player User-Agent, remembers the host, and leaves every
 * other answer alone. The client is internal to the player module, so it is reached by name.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlaybackUserAgentTest {
    private val server = MockWebServer()
    private val browser = "Mozilla/5.0 (Linux; Android 12) LeXiaTest"

    private val networking: Class<*> = Class.forName("com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking")
    private val instance: Any = networking.getField("INSTANCE").get(null)

    // Internal names carry the module's suffix in the compiled class (name$nuvio_…).
    private fun method(name: String) = networking.declaredMethods.first { it.name == name || it.name.startsWith("$name$") }
    private fun client(): OkHttpClient = method("getPlaybackHttpClient").invoke(instance) as OkHttpClient
    private fun clearHosts() = method("clearFallbackUserAgentHostsForTest").invoke(instance)

    @Before fun start() {
        clearHosts()
        server.start()
    }

    @After fun stop() {
        server.shutdown()
        clearHosts()
    }

    private fun get(path: String, ua: String) =
        client().newCall(Request.Builder().url(server.url(path)).header("User-Agent", ua).build()).execute()

    @Test fun refusedBrowserAgentIsRetriedAndRemembered() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val ua = request.getHeader("User-Agent").orEmpty()
                return if (ua.startsWith("Mozilla/")) MockResponse().setResponseCode(403) else MockResponse().setBody("video")
            }
        }
        get("/film.mp4", browser).use {
            assertEquals(200, it.code)
            assertEquals("video", it.body!!.string())
        }
        assertEquals(2, server.requestCount)
        // A home server (here localhost) is never remembered: it is asked the same way again.
        get("/film.mp4", browser).use { assertEquals(200, it.code) }
        assertEquals(4, server.requestCount)
    }

    @Test fun otherAnswersAreLeftAlone() {
        server.enqueue(MockResponse().setResponseCode(404))
        get("/gone.mp4", browser).use { assertEquals(404, it.code) }
        assertEquals(1, server.requestCount)

        // A player agent refused with 403 is not asked again: the refusal is about something else.
        server.enqueue(MockResponse().setResponseCode(403))
        get("/denied.mp4", "ExoPlayerLib/2.0").use { assertEquals(403, it.code) }
        assertEquals(2, server.requestCount)
    }

    /** A cleartext 426 is returned as it is (HTTP/2 needs TLS), without a loop. */
    @Test fun cleartextUpgradeRefusalIsReturned() {
        server.enqueue(MockResponse().setResponseCode(426))
        get("/old.mp4", "ExoPlayerLib/2.0").use { assertEquals(426, it.code) }
        assertTrue(server.requestCount == 1)
    }
}
