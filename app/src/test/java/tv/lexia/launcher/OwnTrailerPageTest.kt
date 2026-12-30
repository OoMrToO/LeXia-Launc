package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.media3.common.Player
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** A channel's own trailer in LeXia's player: made ready on the title's page, late, stuck, and giving way to YouTube's. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class OwnTrailerPageTest {
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }
    private val address = "https://kanaldvod.duhnet.tv/hls/-/I3/us_79_3/us_79_3.smil/playlist.m3u8"
    /** Takes every call and never answers. */
    private val silent = java.net.ServerSocket(0)
    private lateinit var key: String

    /** As on the TV: YouTube gives no direct streams. */
    @Before fun ready() {
        // A page tested before may have left the light looks on: nothing is made ready then.
        Fx.lite = false; Fx.slowOnly = false
        // Nor may what an earlier page was having looked for still be on its way: one thing is made ready at a time.
        val worker = ReadyTrailer::class.java.getDeclaredField("worker").apply { isAccessible = true }.get(ReadyTrailer) as java.util.concurrent.ThreadPoolExecutor
        val end = System.currentTimeMillis() + 60_000
        while (worker.activeCount > 0 && System.currentTimeMillis() < end) Thread.sleep(20)
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        ChannelTrailers.clearForTests()
        OwnTrailers.clearForTests()
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { null }
        ReadyTrailer.letGo()
    }

    @After fun restore() {
        blocked.setLong(YouTubeStreams, 0L)
        ReadyTrailer.letGo()
        ChannelTrailers.clearForTests()
        silent.close()
    }

    /** The series, its channel's trailer at [silent] instead of the channel's own server. */
    private fun series(): Pick {
        val p = Pick.from(JSONObject().put("title", "Uzak Şehir").put("year", "2026").put("id", 7).put("type", "tv").put("countries", JSONArray(listOf("TR")))
            .put("trailer", "abcdefghijk").put("trailers", JSONArray().put(JSONObject().put("k", "abcdefghijk").put("n", "Fragman")).put(JSONObject().put("k", "lmnopqrstuv").put("n", "Türkçe dublaj fragman")))
            .put("own", JSONArray().put(JSONObject().put("u", address).put("n", "1. bölüm fragmanı"))))
        key = ChannelTrailers.key(address)
        @Suppress("UNCHECKED_CAST")
        val known = ChannelTrailers::class.java.getDeclaredField("known").apply { isAccessible = true }.get(ChannelTrailers) as MutableMap<String, String>
        known[key] = "http://127.0.0.1:${silent.localPort}/playlist.m3u8"
        assertEquals(key, p.homeTrailer)
        return p
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun settle() = repeat(20) { Thread.sleep(10); pass(20) }
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 8_000
        while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(20); pass(20) }
    }

    private fun open(p: Pick): org.robolectric.android.controller.ActivityController<TrailerActivity> {
        TrailerActivity::class.java.getDeclaredField("pendingFilms").apply { isAccessible = true }.set(null, listOf(p))
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        return Robolectric.buildActivity(TrailerActivity::class.java, android.content.Intent(app, TrailerActivity::class.java).putExtra("id", p.trailer).putExtra("title", p.title)).setup()
    }

    private fun TrailerActivity.its(name: String): Any? = TrailerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this)

    private fun held() = ReadyTrailer::class.java.getDeclaredField("held").apply { isAccessible = true }.get(ReadyTrailer) as ReadyTrailer.Held?

    @Test fun thePlayerMadeReadyOnTheTitlesPageIsTheOneThatPlays() {
        val p = series()
        val from = Robolectric.buildActivity(Activity::class.java).setup().get()
        ReadyTrailer.ready(from, p)
        until("made ready (light looks: ${Fx.lite})") { ReadyTrailer.heldKey() == key }
        val held = held()!!
        assertFalse("it waits, silent", held.exo.playWhenReady)
        // Asked for again by the same page: not made twice.
        ReadyTrailer.ready(from, p, web = true)
        settle()
        assertSame(held, held())
        val screen = open(p)
        assertSame(held.exo, screen.get().its("exo"))
        assertTrue(held.exo.playWhenReady)
        assertEquals("", ReadyTrailer.heldKey())
        screen.pause().stop().destroy()
    }

    @Test fun leavingTheTitlesPageLetsItGo() {
        val p = series()
        ReadyTrailer.ready(Robolectric.buildActivity(Activity::class.java).setup().get(), p)
        until("made ready (light looks: ${Fx.lite})") { ReadyTrailer.heldKey() == key }
        ReadyTrailer.leaving()
        pass(3_100)
        assertEquals("", ReadyTrailer.heldKey())
    }

    /** Kendi oynatıcımız gecikirse öteki o sırada hazır bekler. */
    @Test fun whileLeXiasPlayerIsLateYouTubesStandsReadyAndThenTakesOver() {
        val p = series()
        val t0 = android.os.SystemClock.uptimeMillis()
        val screen = open(p)
        val a = screen.get()
        try {
            assertEquals(key, a.its("id"))
            // Opening the page has moved the test's clock already.
            fun at(ms: Long) = pass(maxOf(1L, t0 + ms - android.os.SystemClock.uptimeMillis()))
            at(2_300)
            assertNull(a.its("web"))
            at(2_700)
            val web = a.its("web") as WebView
            assertEquals("made ready, not playing", true, a.its("webHeld"))
            assertTrue("held=true" in shadowOf(web).lastLoadDataWithBaseURL.data)
            until("it is given up") { !OwnTrailers.mine(a.its("id") as String) }
            assertEquals(false, a.its("webHeld"))
            assertSame("the very same page", web, a.its("web"))
            assertTrue("play('${a.its("id")}'" in shadowOf(web).lastEvaluatedJavascript)
        } finally {
            screen.pause().stop().destroy()
        }
    }

    /** The page moves on with the title's picture while the trailer waits for the rest of itself. */
    @Test fun aTrailerThatSticksShowsThePictureAndThePauseKeyIsHeard() {
        val screen = open(series())
        val a = screen.get()
        until("LeXia's player") { a.its("nativeMode") == true }
        val listener = a.its("nativeListener") as Player.Listener
        listener.onIsPlayingChanged(true)
        pass(2_000)
        assertEquals(false, a.its("waiting"))
        listener.onPlaybackStateChanged(Player.STATE_BUFFERING)
        pass(1_600)
        assertEquals(true, a.its("waiting"))
        listener.onPlaybackStateChanged(Player.STATE_READY)
        listener.onIsPlayingChanged(true)
        pass(500)
        assertEquals(false, a.its("waiting"))
        screen.pause().stop().destroy()
    }

    @Test fun anEpisodesOwnCopyGivesWayOnlyToTheSameEpisodesOnYouTube() {
        val p = series()
        val from = Robolectric.buildActivity(Activity::class.java).setup().windowFocusChanged(true).get()
        TrailerActivity.openEpisode(from, p, EpisodeTrailers.Found("OWN3aaaaaaa", 3, 1, System.currentTimeMillis(), channel = key))
        until("the trailer page opens") { shadowOf(from).peekNextStartedActivity() != null }
        val intent = shadowOf(from).nextStartedActivity
        assertEquals(key, intent.getStringExtra("id"))
        val screen = Robolectric.buildActivity(TrailerActivity::class.java, intent).setup()
        until("LeXia's player") { screen.get().its("nativeMode") == true }
        TrailerActivity::class.java.getDeclaredMethod("giveUpOnNative").apply { isAccessible = true }.invoke(screen.get())
        settle()
        assertEquals("OWN3aaaaaaa", screen.get().its("id"))
        screen.pause().stop().destroy()
    }

    @Test fun behindThePagesItPlaysInLeXiasPlayerAndYouTubesTakesOverWhenItFails() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val stage = FrameLayout(activity)
        activity.setContentView(stage)
        val t = HeroTrailer(activity, stage)
        fun <T> HeroTrailer.its(name: String): T = HeroTrailer::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this) as T
        val p = series()
        t.start(p.homeTrailer, p)
        settle()
        assertEquals(key, t.its<String>("current"))
        assertNotNull(t.its<Any?>("player"))
        assertFalse(t.its<Boolean>("onWeb"))
        // Refused meanwhile: YouTube's page is never asked for LeXia's own key.
        t.stop()
        OwnTrailers.failed(key)
        t.start(key, p)
        settle()
        assertEquals("lmnopqrstuv", t.its<String>("current"))
        t.release()
    }

    @Test fun theTrailerPageOpensWithItAndGoesOnWithYouTubes() {
        val screen = open(series())
        val a = screen.get()
        settle()
        assertEquals(key, a.its("id"))
        assertEquals("in LeXia's player though YouTube refuses", true, a.its("nativeMode"))
        assertEquals("nothing came yet", false, a.its("nativeStarted"))
        TrailerActivity::class.java.getDeclaredMethod("giveUpOnNative").apply { isAccessible = true }.invoke(a)
        settle()
        assertEquals("lmnopqrstuv", a.its("id"))
        assertEquals(false, a.its("nativeMode"))
        assertFalse(ChannelTrailers.open(key))
        screen.pause().stop().destroy()
    }
}
