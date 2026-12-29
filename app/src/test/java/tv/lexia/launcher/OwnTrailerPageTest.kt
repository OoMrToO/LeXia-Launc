package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.net.Uri
import android.os.Looper
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.media3.common.Player
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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

/**
 * A trailer LeXia's own player opens by itself (a channel's): ready when "Fragman" is pressed, and YouTube's takes over
 * when it does not come (kullanıcı, 29 Aralık: "ben bişey anlamayayım açarken").
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class OwnTrailerPageTest {
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }
    private val address = "https://kanaldvod.duhnet.tv/hls/-/I3/us_79_3/us_79_3.smil/playlist.m3u8"
    private val key = ChannelTrailers.key(address)

    /** Takes every call and never answers: nothing here depends on the line. */
    private val silent = java.net.ServerSocket(0)

    @Before fun ready() {
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        ChannelTrailers.clearForTests()
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { null }
        ReadyTrailer.letGo()
    }

    @After fun restore() {
        blocked.setLong(YouTubeStreams, 0L)
        ChannelTrailers.clearForTests()
        ReadyTrailer.letGo()
        silent.close()
    }

    private fun film(): Pick {
        val p = Pick.from(JSONObject().put("title", "Uzak Şehir").put("id", 7).put("type", "tv").put("countries", JSONArray(listOf("TR")))
            .put("trailer", "abcdefghijk").put("trailers", JSONArray().put(JSONObject().put("k", "abcdefghijk").put("n", "Fragman")))
            .put("own", JSONArray().put(JSONObject().put("u", address).put("n", "1. bölüm fragmanı"))))
        @Suppress("UNCHECKED_CAST")
        (ChannelTrailers::class.java.getDeclaredField("known").apply { isAccessible = true }.get(ChannelTrailers) as MutableMap<String, String>)[key] =
            "http://127.0.0.1:${silent.localPort}/playlist.m3u8"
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

    @Test fun thePlayerMadeReadyOnTheFilmsPageIsTheOneThatPlays() {
        val p = film()
        val from = Robolectric.buildActivity(Activity::class.java).setup().get()
        ReadyTrailer.ready(from, p)
        until("made ready") { ReadyTrailer.heldKey() == key }
        val held = ReadyTrailer::class.java.getDeclaredField("held").apply { isAccessible = true }.get(ReadyTrailer) as ReadyTrailer.Held
        assertFalse("it waits, silent", held.exo.playWhenReady)
        // Asked for again by the same page: not made twice.
        ReadyTrailer.ready(from, p, web = true)
        settle()
        assertSame(held, ReadyTrailer::class.java.getDeclaredField("held").apply { isAccessible = true }.get(ReadyTrailer))
        val screen = open(p)
        assertSame(held.exo, screen.get().its("exo"))
        assertTrue(held.exo.playWhenReady)
        assertEquals("", ReadyTrailer.heldKey())
        screen.pause().stop().destroy()
    }

    @Test fun leavingTheFilmsPageLetsItGo() {
        val from = Robolectric.buildActivity(Activity::class.java).setup().get()
        ReadyTrailer.ready(from, film())
        until("made ready") { ReadyTrailer.heldKey() == key }
        ReadyTrailer.leaving()
        pass(3_100)
        assertEquals("", ReadyTrailer.heldKey())
    }

    /** Kendi oynatıcımız gecikirse öteki o sırada hazır bekler. */
    @Test fun whileLeXiasPlayerIsLateYouTubesStandsReadyAndThenTakesOver() {
        val t0 = android.os.SystemClock.uptimeMillis()
        val screen = open(film())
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
            // Its address is known at once; its server says nothing (7 s).
            at(8_000)
            assertFalse(OwnTrailers.mine(a.its("id") as String))
            assertEquals(false, a.its("webHeld"))
            assertSame("the very same page", web, a.its("web"))
            assertTrue("play('${a.its("id")}'" in shadowOf(web).lastEvaluatedJavascript)
        } finally {
            screen.pause().stop().destroy()
        }
    }

    /** The page moves on with the film's picture while the trailer waits for the rest of itself. */
    @Test fun aTrailerThatSticksShowsTheFilmsPictureAndThePauseKeyIsHeard() {
        val screen = open(film())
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

    @Test fun behindThePagesItPlaysInLeXiasPlayerAndYouTubesTakesOverWhenItFails() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val stage = FrameLayout(activity)
        activity.setContentView(stage)
        val t = HeroTrailer(activity, stage)
        fun <T> HeroTrailer.its(name: String): T = HeroTrailer::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this) as T
        val p = film()
        t.start(p.homeTrailer, p)
        settle()
        assertEquals(key, t.its<String>("current"))
        assertNotNull(t.its<Any?>("player"))
        assertFalse(t.its<Boolean>("onWeb"))
        // Gone from memory between two pages (or refused): YouTube's page is never asked for LeXia's own key.
        t.stop()
        ChannelTrailers.failed(key)
        t.start(key, p)
        settle()
        assertEquals("abcdefghijk", t.its<String>("current"))
        t.release()
    }

    @Test fun theTrailerPageOpensWithItAndGoesOnWithYouTubes() {
        val p = film()
        TrailerActivity::class.java.getDeclaredField("pendingFilms").apply { isAccessible = true }.set(null, listOf(p))
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        val intent = android.content.Intent(app, TrailerActivity::class.java).putExtra("id", p.trailer).putExtra("title", p.title)
        val screen = Robolectric.buildActivity(TrailerActivity::class.java, intent).setup()
        val page = screen.get()
        fun its(name: String): Any? = TrailerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(page)
        settle()
        assertEquals(key, its("id"))
        assertEquals("in LeXia's player though YouTube refuses", true, its("nativeMode"))
        assertEquals("nothing came yet", false, its("nativeStarted"))
        // It would not open: the series' YouTube trailer, in YouTube's player as ever; this one is not asked again.
        TrailerActivity::class.java.getDeclaredMethod("giveUpOnNative").apply { isAccessible = true }.invoke(page)
        settle()
        assertEquals("abcdefghijk", its("id"))
        assertEquals(false, its("nativeMode"))
        assertFalse(ChannelTrailers.open(key))
        screen.pause().stop().destroy()
    }

    // ---------- The list the player is given ----------

    private fun media(group: String, lang: String, more: String = "") =
        "#EXT-X-MEDIA:TYPE=AUDIO,NAME=\"$lang$more\",GROUP-ID=\"$group\",LANGUAGE=\"$lang\",CHANNELS=\"2\"$more,URI=\"https://one.example.com/$group-$lang.m3u8\""

    private fun size(w: Int, h: Int, codecs: String, weight: Int, group: String, range: String = "SDR", carrier: String = "ap") =
        "#EXT-X-STREAM-INF:BANDWIDTH=${weight}00000,AVERAGE-BANDWIDTH=1,CODECS=\"$codecs\",RESOLUTION=${w}x$h,VIDEO-RANGE=$range,AUDIO=\"$group\"\nhttps://$carrier.example.com/$w-$weight-$range-$group.m3u8"

    private val list = listOf(
        "#EXTM3U", "#EXT-X-VERSION:6", "#EXT-X-INDEPENDENT-SEGMENTS",
        media("aac", "en"), media("aac", "tr"), media("aac", "tr", ",CHARACTERISTICS=\"public.accessibility.describes-video\""), media("ac3", "en"), media("ac3", "tr"),
        "#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"subs\",LANGUAGE=\"tr\",NAME=\"Türkçe\",URI=\"https://one.example.com/s.m3u8\"",
        size(3840, 1600, "hvc1.2.4.H150,mp4a.40.2", 280, "aac"), size(3840, 1600, "ac-3,hvc1.2.4.H150", 285, "ac3"),
        size(3840, 1600, "hvc1.2.4.H150,mp4a.40.2", 300, "aac", "PQ"), size(3840, 1600, "dvh1.05.06,mp4a.40.2", 301, "aac", "PQ"),
        size(2560, 1066, "hvc1.2.4.H150,mp4a.40.2", 180, "aac"),
        size(1912, 796, "avc1.640028,mp4a.40.2", 135, "aac"), size(1912, 796, "avc1.640028,mp4a.40.2", 72, "aac"), size(1912, 796, "ac-3,avc1.640028", 138, "ac3"),
        size(1912, 796, "avc1.640028,mp4a.40.2", 135, "aac", carrier = "ak"), size(1004, 418, "avc1.64001f,mp4a.40.2", 20, "aac"),
        "#EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=1,RESOLUTION=1912x796,URI=\"https://one.example.com/i.m3u8\""
    ).joinToString("\n")

    private fun read(height: Int, hdr: Boolean = false, quiet: Boolean = false, fits: (String, Int, Int) -> Boolean = { _, _, _ -> true }) =
        HlsPlaylistParser().parse(Uri.parse("https://a/playlist.m3u8"), TrailerPlaylist.trim(list, height, hdr, quiet, fits).byteInputStream()) as HlsMultivariantPlaylist

    private fun HlsMultivariantPlaylist.sizes() = variants.map { it.url.lastPathSegment!!.removeSuffix(".m3u8") }
    private fun HlsMultivariantPlaylist.sounds() = audios.map { it.url!!.lastPathSegment!!.removeSuffix(".m3u8") }

    @Test fun theSharpestWantedInAllItsWeightsFromOneCarrierInTurkish() {
        val l = read(1080)
        assertEquals(listOf("1912-135-SDR-aac", "1912-72-SDR-aac", "1912-138-SDR-ac3"), l.sizes())
        assertEquals(listOf("aac-tr", "ac3-tr"), l.sounds())
        assertTrue(l.subtitles.isEmpty())
        assertEquals(listOf("2560-180-SDR-aac"), read(1440).sizes())
        assertEquals(listOf("3840-280-SDR-aac", "3840-285-SDR-ac3"), read(2160).sizes())
    }

    @Test fun hdrOnlyWhereItIsWanted() = assertEquals(listOf("3840-300-PQ-aac"), read(2160, hdr = true).sizes())

    @Test fun aSizeTheTvDoesNotPlayIsPassedOver() =
        assertEquals("1912-135-SDR-aac", read(2160, fits = { codec, _, _ -> codec == "avc1" }).sizes()[0])

    @Test fun behindThePagesOnlyASoundWhoseVolumeLeXiaHolds() {
        val l = read(1080, quiet = true)
        assertEquals(listOf("1912-135-SDR-aac", "1912-72-SDR-aac"), l.sizes())
        assertEquals(listOf("aac-tr"), l.sounds())
    }

    @Test fun anotherListIsLeftAsItIs() {
        val media = "#EXTM3U\n#EXTINF:6.0,\na.ts"
        assertEquals(media, TrailerPlaylist.trim(media, 1080, false, false) { _, _, _ -> true })
    }
}
