package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.webkit.WebView
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 30 Aralık: another app opened (its button on the remote) while a trailer was on its way. The trailer began behind it,
 * was heard over the film watched there and stopped it. It waits, and begins when LeXia is in front again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class TrailerBehindTest {
    private fun youTube(n: String) = YouTubeStreams::class.java.getDeclaredField(n).apply { isAccessible = true }
    private val realSend = YouTubeStreams.send
    private val gate = CountDownLatch(1)
    /** Takes every call and never answers: the trailer stays on its way. */
    private val silent = java.net.ServerSocket(0)
    private lateinit var screen: ActivityController<TrailerActivity>

    @Suppress("UNCHECKED_CAST")
    private fun cache() = youTube("cache").get(YouTubeStreams) as MutableMap<String, Pair<Long, TrailerSource>>
    private fun its(n: String): Any? = TrailerActivity::class.java.getDeclaredField(n).apply { isAccessible = true }.get(screen.get())
    private fun call(n: String) = TrailerActivity::class.java.getDeclaredMethod(n).apply { isAccessible = true }.invoke(screen.get())
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun settle() = repeat(30) { Thread.sleep(10); pass(20) }
    private val plays get() = (its("exo") as ExoPlayer?)?.playWhenReady == true

    @Before fun ready() {
        youTube("blockedUntil").setLong(YouTubeStreams, 0L)
        youTube("visitor").set(YouTubeStreams, "v")
        youTube("visitorAt").setLong(YouTubeStreams, System.currentTimeMillis())
        TrailerActivity::class.java.getDeclaredField("nativeOffUntil").apply { isAccessible = true }.setLong(null, 0L)
        cache().clear()
        ChannelTrailers.clearForTests()
        OwnTrailers.clearForTests()
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { null }
        Prefs(ApplicationProvider.getApplicationContext()).trailerNative = true
    }

    @After fun tearDown() {
        gate.countDown()
        silent.close()
        screen.pause().stop().destroy()
        YouTubeStreams.send = realSend
        youTube("blockedUntil").setLong(YouTubeStreams, 0L)
        cache().clear()
        ChannelTrailers.clearForTests()
        StreailerTrailers.clearForTests()
    }

    private fun open(vararg keys: String): Pick {
        val p = Pick(
            title = "Ray Gunn", meta = "", overview = "", backdrop = "/behind.jpg", reason = "", trailer = keys.first(), logo = "", imdb = 0.0,
            year = "2026", genres = emptyList(), runtime = 0, id = 960001, trailers = keys.map { Video(it, "Orijinal fragman") }, imdbId = "tt99960001"
        )
        TrailerActivity::class.java.getDeclaredField("pendingFilms").apply { isAccessible = true }.set(null, listOf(p))
        val app = ApplicationProvider.getApplicationContext<Application>()
        screen = Robolectric.buildActivity(TrailerActivity::class.java, Intent(app, TrailerActivity::class.java).putExtra("id", p.trailer).putExtra("title", p.title)).setup()
        return p
    }

    /** YouTube's streams are there for [key], at every size. */
    private fun streams(key: String) {
        for (h in listOf(720, 1080, 1440, 2160)) for (hdr in listOf(true, false))
            cache()["$key|$h|$hdr"] = System.currentTimeMillis() to TrailerSource("http://127.0.0.1:${silent.localPort}/x.mp4", null, false, "ua", emptyList(), 1080)
    }

    private fun leave() { screen.pause().stop() }
    private fun comeBack() { screen.restart().start().resume() }

    @Test fun foundWhileAnotherAppIsInFrontItBeginsOnReturn() {
        StreailerTrailers.fetch = { gate.await(5, TimeUnit.SECONDS); null }
        open("AAAAAAAAAA1")
        streams("AAAAAAAAAA1")
        pass(50)
        assertNull("still looked for", its("exo"))
        leave()
        gate.countDown()
        settle()
        pass(60_000)
        assertFalse("it plays behind the other app", plays)
        assertEquals("nothing is given up meanwhile", "AAAAAAAAAA1", its("id"))
        comeBack()
        settle()
        assertTrue("it begins on return", plays)
    }

    @Test fun youTubesPlayerDoesNotBeginBehindAnotherAppEither() {
        YouTubeStreams.send = { r ->
            gate.await(5, TimeUnit.SECONDS)
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("")
                .body("""{"playabilityStatus":{"status":"LOGIN_REQUIRED"}}""".toResponseBody("application/json".toMediaType())).build()
        }
        open("AAAAAAAAAA1")
        settle()
        assertEquals(false, its("webLoaded"))
        leave()
        gate.countDown()
        val end = System.currentTimeMillis() + 5_000
        while (!YouTubeStreams.blocked() && System.currentTimeMillis() < end) settle()
        settle()
        assertTrue("YouTube asked for a sign-in", YouTubeStreams.blocked())
        assertEquals("its page is not loaded behind the other app", false, its("webLoaded"))
        comeBack()
        settle()
        assertEquals("it is on return", true, its("webLoaded"))
    }

    @Test fun leftWhileYouTubesPageLoadsItIsLetGoAndComesOnReturn() {
        youTube("blockedUntil").setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        open("AAAAAAAAAA1")
        settle()
        val web = its("web") as WebView
        assertEquals("on its way", true, its("webLoaded"))
        assertEquals(false, its("playing"))
        leave()
        assertEquals("about:blank", shadowOf(web).lastLoadedUrl)
        pass(60_000)
        assertEquals("AAAAAAAAAA1", its("id"))
        comeBack()
        settle()
        assertEquals(true, its("webLoaded"))
        assertNotNull(its("web"))
    }

    @Test fun whatIsReadyButNotBegunIsNotGivenUpWhileAway() {
        streams("AAAAAAAAAA1")
        streams("BBBBBBBBBB2")
        open("AAAAAAAAAA1", "BBBBBBBBBB2")
        settle()
        assertTrue(plays)
        leave()
        assertFalse(plays)
        pass(60_000)
        assertEquals("the film's next one is not tried", "AAAAAAAAAA1", its("id"))
        comeBack()
        settle()
        assertTrue(plays)
    }

    // The TV gives the picture chip to the app in front: the trailer breaks off here, through no fault of its own.
    @Test fun brokenOffWhileAwayIsNotTheTrailersFault() {
        // A channel's own, in LeXia's player.
        val key = ChannelTrailers.key("https://kanaldvod.duhnet.tv/hls/-/I3/us_79_3/us_79_3.smil/playlist.m3u8")
        @Suppress("UNCHECKED_CAST")
        val known = ChannelTrailers::class.java.getDeclaredField("known").apply { isAccessible = true }.get(ChannelTrailers) as MutableMap<String, String>
        known[key] = "http://127.0.0.1:${silent.localPort}/playlist.m3u8"
        open(key, "BBBBBBBBBB2")
        settle()
        assertEquals(key, its("id"))
        leave()
        call("giveUpOnNative")
        settle()
        assertTrue("it may play again", ChannelTrailers.open(key))
        assertFalse(plays)
        comeBack()
        settle()
        assertEquals(key, its("id"))
        assertTrue(plays)
    }
}
