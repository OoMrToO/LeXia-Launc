package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaNuvio
import com.nuvio.tv.LeXiaPlayerActivity
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.ProxyHeaders
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.repository.StreamRepository
import com.nuvio.tv.ui.screens.player.PlayerViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowMediaCodecList
import java.net.InetAddress
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * İki kaynak yarışı, end to end: the real source page searches, asks its two best sources, and opens
 * the player with the one that answered; the real player screen then plays that address from a real
 * local server, through a redirect to another site, until the film's own sound reaches the speaker.
 *
 * Not checked here: the picture (there is no video chip; the stand-in decoder shows no frame) and the
 * headers of the player's own requests after the redirect (its shared client: PlaybackSecurityTest).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class RaceToPlayerTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val loopback: InetAddress = InetAddress.getByName("127.0.0.1")
    private val film = javaClass.getResourceAsStream("/oynatma/film.mp4")!!.readBytes()
    private val servers = mutableListOf<MockWebServer>()
    private val login = mapOf("Cookie" to "sid=abc", "X-Api-Key" to "key-2", "Referer" to "https://provider.example/")

    @After fun stop() { servers.forEach { runCatching { it.shutdown() } } }

    /** Sound that reached the TV's speaker (not silence), in samples. */
    private val heard = AtomicInteger()
    private val speaker = ShadowAudioTrack.OnAudioDataWrittenListener { _, data, _ ->
        for (i in 0 until data.size - 1 step 2) if (data[i].toInt() or data[i + 1].toInt() != 0) heard.incrementAndGet()
    }

    private class Asked(val server: MockWebServer, val requests: MutableList<RecordedRequest>)

    private fun server(answer: (RecordedRequest) -> MockResponse): Asked {
        val seen = Collections.synchronizedList(mutableListOf<RecordedRequest>())
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse { seen += request; return answer(request) }
        }
        s.start(loopback, 0)
        servers += s
        return Asked(s, seen)
    }

    /** The film's bytes as a video server gives them: the range that was asked. */
    private fun bytes(request: RecordedRequest): MockResponse {
        val (from, to) = Regex("bytes=(\\d+)-(\\d*)").find(request.getHeader("Range").orEmpty())
            ?.destructured?.let { (a, b) -> a.toInt() to (b.toIntOrNull() ?: film.lastIndex) } ?: (0 to film.lastIndex)
        if (from > film.lastIndex) return MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */${film.size}")
        val end = minOf(to, film.lastIndex)
        return MockResponse().setResponseCode(206).setHeader("Content-Type", "video/mp4").setHeader("Accept-Ranges", "bytes")
            .setHeader("Content-Range", "bytes $from-$end/${film.size}")
            .setBody(Buffer().write(film, from, end - from + 1))
    }

    private fun wait(ms: Long, done: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            // The main thread's clock moves with real time, so delayed posts and the race's limit run.
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            if (done()) return true
            Thread.sleep(50)
        }
        return false
    }

    /** Opens a screen as the TV does, without Robolectric's own wait for the picture to rest (it never does here). */
    private fun <A : Activity> open(screen: Class<A>, intent: Intent): ActivityController<A> =
        Robolectric.buildActivity(screen, intent).also {
            it.create().start().postCreate(null).resume()
            Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(it.get(), it.get().window.decorView)
            Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(it.get())
        }

    private fun close(screen: ActivityController<*>) {
        screen.get().finish()
        screen.pause().stop().destroy()
    }

    private fun source(site: String, address: String) = Stream(
        name = "$site - 1080p", title = "Deneme Filmi dublaj", description = null, url = address, ytId = null, infoHash = null,
        fileIdx = null, externalUrl = null, addonName = site, addonLogo = null,
        behaviorHints = StreamBehaviorHints(null, null, null, ProxyHeaders(login, null))
    )

    private fun search(vararg found: Stream) {
        val groups = found.map { AddonStreams(it.addonName, null, listOf(it)) }
        LeXiaNuvio.streams = object : StreamRepository {
            override fun setLocalPluginSearchPaused(paused: Boolean) = Unit
            override fun getStreamsFromAllAddons(
                type: String, videoId: String, season: Int?, episode: Int?, forceRefresh: Boolean,
                priorityBingeGroup: String?, preferredPluginOnly: Boolean, continuePluginOnly: Boolean
            ): Flow<NetworkResult<List<AddonStreams>>> = flowOf(NetworkResult.Success(groups))
            override suspend fun getCachedStreamsFromAllAddons(type: String, videoId: String, season: Int?, episode: Int?): List<AddonStreams>? = null
            override suspend fun getStreamsFromAddon(addon: Addon, type: String, videoId: String): NetworkResult<List<Stream>> =
                NetworkResult.Success(emptyList())
        }
    }

    /** Whichever of the two answers is the one played: the page's favourite does not hide a wrong hand-over. */
    @Test fun theSiteThatAnswersIsPlayed() {
        ShadowAudioTrack.addAudioDataListener(speaker)
        race(winner = 0)
        race(winner = 1)
    }

    private fun race(winner: Int) {
        // Screen frames come every 16 ms of the clock [wait] moves. By default each frame moves the clock
        // itself: a film is over at once, and an endless animation never lets the page open.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
        ShadowMediaCodecList.addCodec(
            MediaCodecInfoBuilder.newBuilder().setName("c2.test.avc.decoder").setCapabilities(
                MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder()
                    .setMediaFormat(MediaFormat.createVideoFormat("video/avc", 1920, 1080))
                    .setProfileLevels(arrayOf(MediaCodecInfo.CodecProfileLevel().apply {
                        profile = MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                        level = MediaCodecInfo.CodecProfileLevel.AVCLevel51
                    }))
                    .setColorFormats(intArrayOf(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible))
                    .build()
            ).build()
        )
        val cdn = server { bytes(it) }
        val sites = (0..1).map { i ->
            server {
                if (i == winner) MockResponse().setResponseCode(302).setHeader("Location", "http://127.0.0.1:${cdn.server.port}/film.mp4")
                else MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
            }
        }
        val addresses = sites.mapIndexed { i, s -> "http://localhost:${s.server.port}/site$i/film.mp4" }
        search(source("SiteA", addresses[0]), source("SiteB", addresses[1]))
        Prefs(app).playAutoSource = true
        // The page searches only when an add-on is installed; its answers come from [search]. Its address is closed.
        app.getSharedPreferences("media_addons", Application.MODE_PRIVATE).edit().putString("installed_v1",
            """[{"url":"http://127.0.0.1:9","id":"test","name":"Test","types":["movie"],"resources":["stream"],"enabled":true}]""").commit()
        val pick = Pick(
            title = "Deneme Filmi", meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
            imdb = 7.0, year = "2026", genres = listOf("Dram"), runtime = 0, id = winner + 1, imdbId = "tt000000${winner + 1}"
        )
        val page = Intent(app, MediaSourcePickerActivity::class.java).putExtra("media.pick", pick.toJson().toString())
        val source = open(MediaSourcePickerActivity::class.java, page)
        var opened: Intent? = null
        wait(30_000) {
            opened = shadowOf(source.get()).nextStartedActivityForResult?.intent
            opened != null
        }
        assertNotNull("the page opened no player", opened)
        assertEquals(LeXiaPlayerActivity::class.java.name, opened!!.component!!.className)
        sites.forEachIndexed { i, s -> assertTrue("site $i was not in the race", s.requests.isNotEmpty()) }
        val asked = sites[winner].requests.size
        val given = cdn.requests.size
        // The race's own question took no login header to the other site.
        assertTrue(given > 0)
        cdn.requests.toList().forEach { assertNull(it.getHeader("Cookie")); assertNull(it.getHeader("X-Api-Key")) }

        heard.set(0)
        val player = open(LeXiaPlayerActivity::class.java, opened!!)
        val model = ViewModelProvider(player.get())[PlayerViewModel::class.java]
        var said = "no player"
        val plays = wait(40_000) {
            val p = model.exoPlayer
            said = "state=${p?.playbackState} playing=${p?.isPlaying} at=${p?.currentPosition} of=${p?.duration} " +
                "heard=${heard.get()} error=${p?.playerError} said=${model.uiState.value.error}"
            // On a slow machine the short film may be over between two looks: played to its end counts as well.
            p != null && p.playerError == null && p.currentPosition > 3_000 && heard.get() > 8_000 &&
                (p.playbackState == Player.STATE_READY && p.isPlaying || p.playbackState == Player.STATE_ENDED)
        }
        assertTrue("it does not play: $said", plays)
        assertEquals(addresses[winner], model.exoPlayer!!.currentMediaItem!!.localConfiguration!!.uri.toString())
        assertEquals(12_000.0, model.exoPlayer!!.duration.toDouble(), 500.0)
        // The player asked the winner itself, with its headers.
        assertTrue(sites[winner].requests.size > asked)
        assertTrue(cdn.requests.size > given)
        sites[winner].requests.toList().forEach { asks -> login.forEach { (k, v) -> assertEquals(k, v, asks.getHeader(k)) } }
        close(player)
        close(source)
    }
}
