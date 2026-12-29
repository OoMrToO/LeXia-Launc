package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.net.InetAddress
import java.time.Duration

/**
 * Yumuşak duraklatma on the trailer page (24 Aralık), with a real trailer file from a real local server in
 * LeXia's own player: the sound goes down before the pause and before the channel's own card, and comes
 * up softly to the trailer's own level. YouTube's embedded player: scripts/test_trailerpage.js.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class, shadows = [RaceToPlayerTest.Speaker::class])
class TrailerSoftPauseTest {
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }
    private val film = javaClass.getResourceAsStream("/oynatma/betimleme.mkv")!!.readBytes()
    private val server = MockWebServer()

    @Before fun ready() {
        // Frames at the clock's pace (else every animation is over at once, and its time with it).
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val from = Regex("bytes=(\\d+)-").find(request.getHeader("Range").orEmpty())?.groupValues?.get(1)?.toInt() ?: 0
                return MockResponse().setResponseCode(if (from > 0) 206 else 200).setHeader("Accept-Ranges", "bytes")
                    .apply { if (from > 0) setHeader("Content-Range", "bytes $from-${film.lastIndex}/${film.size}") }
                    .setBody(Buffer().write(film, from, film.size - from))
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After fun tearDown() {
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        blocked.setLong(YouTubeStreams, 0L)
        server.shutdown()
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun until(ms: Long, done: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            pass(10)
            if (done()) return true
            Thread.sleep(10)
        }
        return false
    }

    @Test fun aPausedTrailerGoesQuietFirstAndSoDoesItsEnd() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val intent = Intent(app, TrailerActivity::class.java).putExtra("id", "AAAAAAAAAA1").putExtra("title", "Deneme")
        val screen = Robolectric.buildActivity(TrailerActivity::class.java, intent).setup()
        val page = screen.get()
        fun <T> field(name: String): T {
            @Suppress("UNCHECKED_CAST")
            return TrailerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(page) as T
        }
        // A page whose own card stands where YouTube's end screen starts, a little after the fifth second here.
        val source = TrailerSource(server.url("/film.mkv").toString(), null, false, "deneme", emptyList(), 1080, "Deneme | Resmî Fragman", channel = "Netflix Türkiye", endAt = 5_600, level = 0.5f)
        TrailerActivity::class.java.getDeclaredMethod("playNative", TrailerSource::class.java, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(page, source, 0, false)
        val exo = field<ExoPlayer>("exo")
        assertTrue("it plays: ${exo.playerError}", until(20_000) { exo.isPlaying })
        assertTrue(until(4_000) { exo.volume > 0.49f })

        fun ok() { page.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)); page.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)) }
        ok()
        assertTrue("still plays while it goes quiet", exo.playWhenReady)
        val levels = ArrayList<Float>()
        while (exo.playWhenReady && levels.size < 40) { pass(5); levels += exo.volume }
        assertTrue("paused after ${levels.size * 5} ms", levels.size in 10..24)
        assertEquals("down, never up", levels.sortedDescending(), levels)
        assertEquals("silent as it stops", 0f, levels.last(), 0.001f)
        pass(400)
        assertFalse(exo.isPlaying)
        assertTrue("the pause has its look", field("paused"))

        ok()
        assertTrue(exo.playWhenReady)
        pass(40)
        assertTrue("up softly: ${exo.volume}", exo.volume < 0.4f)
        pass(400)
        assertEquals("to the trailer's own level", 0.5f, exo.volume, 0.001f)

        assertTrue(until(8_000) { exo.currentPosition > 4_900 })
        assertEquals(0.5f, exo.volume, 0.001f)
        var last = 1f
        assertTrue(until(4_000) { if (exo.playWhenReady) last = exo.volume; field<Any?>("endCard") != null })
        assertTrue("its end came quietly: $last", last < 0.1f)
        assertTrue("and not early: ${exo.currentPosition}", exo.currentPosition in 5_500..5_900)
        page.finish()
        screen.pause().stop().destroy()
    }
}
