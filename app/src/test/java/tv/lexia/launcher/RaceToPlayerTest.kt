package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.SurfaceTexture
import android.media.AudioTrack
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.Surface
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaCinema
import com.nuvio.tv.LeXiaNuvio
import com.nuvio.tv.LeXiaPlayerActivity
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.repository.LeXiaLeft
import com.nuvio.tv.data.repository.LeXiaProgress
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.ProxyHeaders
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.repository.StreamRepository
import com.nuvio.tv.ui.screens.player.PlayerEvent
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowMediaCodecList
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * İki kaynak yarışı, end to end: the real source page searches, asks its two best sources, and opens
 * the player with the one that answered; the real player screen then plays that address from a real
 * local server, through a redirect to another site, until the film's own sound reaches the speaker.
 * And what the player says of its source when it is left ("Devam et"), by every way out.
 *
 * Not checked here: the picture (there is no video chip; the stand-in decoder shows no frame) and the
 * headers of the player's own requests after the redirect (its shared client: PlaybackSecurityTest).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class, shadows = [RaceToPlayerTest.Speaker::class])
class RaceToPlayerTest {
    /**
     * A speaker as a TV's: it takes half a second of sound ahead and plays it at the clock's pace. Robolectric's takes
     * everything and has played it the moment it is written, so whenever playback began before all of the film's sound
     * was handed over, the film was over at once (pr-build, 24 Aralık; never on its own, always after the other tests).
     */
    @Implements(AudioTrack::class)
    class Speaker : ShadowAudioTrack() {
        @RealObject private lateinit var track: AudioTrack
        private var played = 0.0
        private var at = 0L

        private fun written() = super.getPlaybackHeadPosition()

        private fun playedSoFar(): Int {
            val now = SystemClock.uptimeMillis()
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) played = minOf(played + (now - at) * track.sampleRate / 1000.0, written().toDouble())
            at = now
            return played.toInt()
        }

        @Implementation public override fun getPlaybackHeadPosition(): Int = playedSoFar()
        @Implementation public override fun play() { playedSoFar(); super.play() }
        @Implementation fun pause() { playedSoFar(); Shadow.directlyOn<Any, AudioTrack>(track, AudioTrack::class.java, "pause") }
        @Implementation public override fun flush() { super.flush(); played = 0.0 }

        @Implementation(minSdk = 29)
        public override fun native_write_native_bytes(data: ByteBuffer, from: Int, size: Int, format: Int, wait: Boolean): Int {
            val room = (track.sampleRate / 2 - (written() - playedSoFar())) * track.format.frameSizeInBytes
            return if (room <= 0) 0 else super.native_write_native_bytes(data, from, minOf(size, room), format, wait)
        }
    }

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val loopback: InetAddress = InetAddress.getByName("127.0.0.1")
    private val film = javaClass.getResourceAsStream("/oynatma/film.mp4")!!.readBytes()
    /** The same film with two sounds, both "Türkçe": a narrator's first and marked as the file's default, then its own. */
    private val narrated = javaClass.getResourceAsStream("/oynatma/betimleme.mkv")!!.readBytes()
    private val servers = mutableListOf<MockWebServer>()
    private val login = mapOf("Cookie" to "sid=abc", "X-Api-Key" to "key-2", "Referer" to "https://provider.example/")

    private val before = LeXiaNuvio.streams
    @After fun stop() {
        LeXiaNuvio.streams = before
        PlayerStage.freshDecoders()
        servers.forEach { runCatching { it.shutdown() } }
    }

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
    private fun bytes(request: RecordedRequest, film: ByteArray = this.film): MockResponse {
        val (from, to) = Regex("bytes=(\\d+)-(\\d*)").find(request.getHeader("Range").orEmpty())
            ?.destructured?.let { (a, b) -> a.toInt() to (b.toIntOrNull() ?: film.lastIndex) } ?: (0 to film.lastIndex)
        if (from > film.lastIndex) return MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */${film.size}")
        val end = minOf(to, film.lastIndex)
        return MockResponse().setResponseCode(206).setHeader("Content-Type", "video/mp4").setHeader("Accept-Ranges", "bytes")
            .setHeader("Content-Range", "bytes $from-$end/${film.size}")
            .setBody(Buffer().write(film, from, end - from + 1))
    }

    /**
     * Both clocks pass: the main thread's, which moves here (its frames, delayed posts, the race's limit), and the
     * real one, which the film's own threads and the coroutines' delays go by. On a slow machine (pr-build) the
     * screen had seen only a few frames in half a second of real time (25 Aralık).
     */
    private fun wait(ms: Long, done: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        val shown = SystemClock.uptimeMillis() + ms
        while (System.currentTimeMillis() < end || SystemClock.uptimeMillis() < shown) {
            // Who tells Compose of a changed state belongs to the first test's screen clock too ([PlayerStage.freshCompose]).
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            if (done()) return true
            Thread.sleep(50)
        }
        return false
    }

    /**
     * What the source page left for the credits ("Bunu sevdiysen", a scene in them) goes: these films last a few
     * seconds, so their credits begin at once, and the cards took the first OK. Only pr-build saw it, where the
     * internet is open and the page finds films to offer (25 Aralık).
     */
    private fun nothingInTheCredits() {
        LeXiaCinema.suggestions = emptyList()
        LeXiaCinema.creditsScene = 0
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

    /** One test: Compose keeps one frame clock for the whole process, and it stands still once Robolectric resets after a test. */
    @Test fun fromTheRaceToLeavingThePlayer() {
        tv()
        theSiteThatAnswersIsPlayed()
        thePlayerSaysWhatItWasLeftOn()
        theFilmsOwnSoundAndASoftPause()
    }

    /** Whichever of the two answers is the one played: the page's favourite does not hide a wrong hand-over. */
    private fun theSiteThatAnswersIsPlayed() {
        ShadowAudioTrack.addAudioDataListener(speaker)
        race(winner = 0)
        race(winner = 1)
    }

    /** "Devam et" goes by what the player says as it is left: another source or episode chosen in it, whichever way out. */
    private fun thePlayerSaysWhatItWasLeftOn() {
        val site = server { bytes(it) }
        fun at(path: String) = "http://localhost:${site.server.port}/$path/film.mp4"
        search(source("SiteC", at("c")))
        val told = mutableListOf<LeXiaLeft>()
        fun opened(test: (ActivityController<LeXiaPlayerActivity>, PlayerViewModel) -> Unit) {
            told.clear()
            nothingInTheCredits()
            LeXiaPlayerActivity.progress = object : LeXiaProgress {
                override fun positionMs(key: String) = 0L
                override fun durationMs(key: String) = 0L
                override fun save(key: String, positionMs: Long, durationMs: Long, creditsMs: Long) = false
                override fun finished(key: String) = Unit
                override fun left(now: LeXiaLeft) { told += now }
            }
            val player = open(LeXiaPlayerActivity::class.java, LeXiaPlayerActivity.intent(
                app, at("a"), "Deneme Dizisi", contentId = "tt0000009", contentType = "series", videoId = "tt0000009:1:1",
                season = 1, episode = 1, headers = login, streamName = "SiteA - 1080p", addonName = "SiteA"
            ))
            val model = ViewModelProvider(player.get())[PlayerViewModel::class.java]
            plays(model, at("a"))
            test(player, model)
            LeXiaPlayerActivity.progress = null
        }
        fun answer(player: LeXiaPlayerActivity, result: Int) = LeXiaPlayerActivity::class.java.declaredMethods
            .first { it.name == "answer" }.apply { isAccessible = true }.invoke(player, result, null, null, null, -1, null)
        fun what(l: LeXiaLeft) = listOf(l.url, l.name, l.addonName, l.changed, l.elsewhere, l.silent)

        opened { player, model ->
            // The TV goes to sleep, and wakes.
            player.pause()
            assertEquals(listOf(at("a"), "SiteA - 1080p", "SiteA", false, null, false), what(told.single()))
            assertTrue("it played: ${told[0].playedMs}", told[0].playedMs > 0)
            player.resume()
            // Another source, from the player's own list.
            model.onEvent(PlayerEvent.OnSourceStreamSelected(source("SiteB", at("b"))))
            plays(model, at("b"))
            player.pause()
            assertEquals(listOf(at("b"), "SiteB - 1080p", "SiteB", true, null, false), what(told.last()))
            login.forEach { (k, v) -> assertEquals(v, told.last().headers[k]) }
            player.resume()
            // One that does not open is not what it was left on.
            model.onEvent(PlayerEvent.OnSourceStreamSelected(source("SiteD", "http://127.0.0.1:9/film.mp4")))
            wait(1_500) { false }
            player.pause()
            assertEquals(at("b"), told.last().url)
            player.resume()
            // Another episode; then the Home key: Android closes the player by itself.
            model.onEvent(PlayerEvent.OnEpisodeSelected(Video("tt0000009:1:2", "İkinci", null, null, season = 1, episode = 2, overview = null)))
            assertTrue("its sources", wait(10_000) { model.uiState.value.episodeStreamsEpisode == 2 })
            model.onEvent(PlayerEvent.OnEpisodeStreamSelected(source("SiteC", at("c"))))
            plays(model, at("c"))
            player.get().finish()
            player.pause()
            assertEquals(listOf(at("c"), "SiteC - 1080p", "SiteC", true, "tt0000009:1:2", true), what(told.last()))
            val n = told.size
            player.stop().destroy()
            assertEquals("told once", n, told.size)
        }
        // Closed with Geri: the source page is answered.
        opened { player, _ ->
            answer(player.get(), Activity.RESULT_CANCELED)
            player.pause().stop().destroy()
            assertEquals(listOf(at("a"), "SiteA - 1080p", "SiteA", false, null, false), what(told.single()))
        }
        // Asleep when the Home key closes it: no pause any more.
        opened { player, _ ->
            player.pause().stop()
            player.get().finish()
            player.destroy()
            assertEquals(listOf(false, true), told.map { it.silent })
        }
        // It broke off: nothing to go on from.
        opened { player, _ ->
            answer(player.get(), LeXiaPlayerActivity.RESULT_FAILED)
            player.pause().stop().destroy()
            assertEquals(0, told.size)
        }
    }

    /** Doğru ses izi and Yumuşak duraklatma (24 Aralık), in the player itself, by the remote's keys. */
    private fun theFilmsOwnSoundAndASoftPause() {
        val site = server { bytes(it, narrated) }
        val address = "http://localhost:${site.server.port}/n/film.mkv"
        fun opened(test: (LeXiaPlayerActivity, PlayerViewModel) -> Unit) {
            nothingInTheCredits()
            val player = open(LeXiaPlayerActivity::class.java, LeXiaPlayerActivity.intent(
                // A name no list on the internet knows: what it says of a real film (tt0000010 is one, of 1895) could
                // put a button of its own over it where the internet is open (pr-build).
                app, address, "Deneme Filmi", contentId = "deneme:film", contentType = "movie", videoId = "deneme:film",
                headers = login, streamName = "SiteN - 1080p", addonName = "SiteN"
            ))
            val model = ViewModelProvider(player.get())[PlayerViewModel::class.java]
            plays(model, address)
            test(player.get(), model)
            close(player)
        }
        fun sound(model: PlayerViewModel) = model.uiState.value.let { st -> st.audioTracks.getOrNull(st.selectedAudioTrackIndex)?.name.orEmpty() }
        opened { player, model ->
            assertEquals(2, model.uiState.value.audioTracks.size)
            assertTrue(sound(model), "Betimleme" !in sound(model) && "Türkçe" in sound(model))

            val exo = model.exoPlayer!!
            fun ok() = SystemClock.uptimeMillis().let { t ->
                for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) player.dispatchKeyEvent(KeyEvent(t, t, action, KeyEvent.KEYCODE_DPAD_CENTER, 0))
            }
            fun stands() = model.uiState.value.let { "state=${exo.playbackState} at=${exo.currentPosition} playing=${it.isPlaying} volume=${exo.volume} skip=${it.activeSkipInterval} controls=${it.showControls} pause screen=${it.showPauseOverlay}" }
            fun pausesSoftly(how: String) {
                ok()
                val down = mutableListOf(exo.volume)
                var ms = 0
                while (exo.playWhenReady && ms < 1_000) {
                    shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(5))
                    ms += 5
                    if (exo.playWhenReady) down += exo.volume
                }
                assertTrue("$how: paused after $ms ms, ${stands()}", !exo.playWhenReady && ms <= 100)
                assertEquals("$how: only ever quieter", down.sortedDescending(), down)
                assertTrue("$how: $down", down.distinct().size >= 4 && down.last() == 0f)
            }
            fun waitsQuietly(how: String) {
                wait(500) { false }
                assertTrue("$how: it waits quietly: ${stands()}", !exo.playWhenReady && exo.volume <= 0.1f)
            }
            fun goesOn(how: String) {
                ok()
                assertTrue("$how: goes on: ${stands()}", wait(3_000) { exo.isPlaying })
                assertTrue("$how: full again: ${stands()}", wait(3_000) { exo.volume == 1f })
            }
            // OK while the film plays and nothing is over it: in its first moment, its sound still rising.
            assertTrue("rising: ${stands()}", exo.volume < 1f)
            pausesSoftly("as it starts")
            // Again at once: the controls come up, and their "Oynat" has the remote only a quarter of a second later.
            goesOn("right after")
            // Its sound full, the controls gone by themselves.
            assertTrue("alone again: ${stands()}", wait(10_000) { !model.uiState.value.showControls })
            pausesSoftly("nothing on the screen")
            waitsQuietly("nothing on the screen")
            goesOn("nothing on the screen")
            // The same from the bar at the bottom, where OK is its own.
            if (!model.uiState.value.showControls) model.onEvent(PlayerEvent.OnToggleControls)
            assertTrue("the controls: ${stands()}", wait(3_000) { model.uiState.value.showControls })
            wait(500) { false }
            pausesSoftly("on the bar")
            waitsQuietly("on the bar")
            goesOn("on the bar")
            // The narrator's, chosen by the viewer: theirs, here and the next time.
            model.onEvent(PlayerEvent.OnSelectAudioTrack(0))
            assertTrue(wait(5_000) { "Betimleme" in sound(model) })
            wait(1_000) { false }
            assertTrue(sound(model), "Betimleme" in sound(model))
        }
        opened { _, model ->
            wait(1_000) { false }
            assertTrue("chosen last time: ${sound(model)}", "Betimleme" in sound(model))
        }
    }

    /** [address] is played until its picture is on. The stand-in decoder shows none, so the player hears of its first frame from here. */
    private fun plays(model: PlayerViewModel, address: String) {
        fun stood() = model.uiState.value.let { "$address: on=${it.currentStreamUrl} playing=${it.isPlaying} loading=${it.isBuffering} cover=${it.showLoadingOverlay} error=${it.error}" } +
            " state=${model.exoPlayer?.playbackState} at=${model.exoPlayer?.currentPosition}"
        val ready = wait(30_000) {
            model.exoPlayer?.let { it.playbackState == Player.STATE_READY && it.currentMediaItem?.localConfiguration?.uri.toString() == address } == true
        }
        assertTrue(stood(), ready)
        val screen = Surface(SurfaceTexture(0))
        val player = model.exoPlayer!!.apply {
            setVideoSurface(screen)
        }
        val frames = generateSequence<Class<*>>(player.javaClass) { it.superclass }
            .firstNotNullOf { c -> c.declaredFields.firstOrNull { it.name == "componentListener" } }.apply { isAccessible = true }.get(player)!!
        frames.javaClass.getMethod("onRenderedFirstFrame", Any::class.java, Long::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(frames, screen, 0L)
        val on = wait(10_000) {
            model.uiState.value.let { it.currentStreamUrl == address && it.isPlaying && !it.isBuffering && !it.showLoadingOverlay }
        }
        assertTrue(stood(), on)
    }

    /** A TV that shows H.264, its frames coming with the clock [wait] moves. */
    private fun tv() {
        // Screen frames come every 16 ms of the clock [wait] moves. By default each frame moves the clock
        // itself: a film is over at once, and an endless animation never lets the page open.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
        // Another test's player before this one, in the same JVM: the page would wait for that one's screen clock.
        PlayerStage.freshCompose()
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
        PlayerStage.freshDecoders()
    }

    private fun race(winner: Int) {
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
            // Numbers no list on the internet knows: 2 is a real film, and pr-build found films like it.
            imdb = 7.0, year = "2026", genres = listOf("Dram"), runtime = 0, id = 2_000_000_001 + winner, imdbId = "tt9999999${winner + 1}"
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
