package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.view.KeyEvent
import com.nuvio.tv.LeXiaNuvio
import com.nuvio.tv.LeXiaPlayerActivity
import com.nuvio.tv.LeXiaSources
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.repository.StreamRepository
import com.nuvio.tv.ui.screens.player.NextEpisodeInfo
import com.nuvio.tv.ui.screens.player.PlayerEvent
import com.nuvio.tv.ui.screens.player.PostPlayMode
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** An episode (2×5) in the real player: the way to the next one, and the list of all of them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class, shadows = [RaceToPlayerTest.Speaker::class])
class PlayerSeriesTest {
    private lateinit var st: PlayerStage
    private val before = LeXiaNuvio.streams
    private val OK = KeyEvent.KEYCODE_DPAD_CENTER
    private val DOWN = KeyEvent.KEYCODE_DPAD_DOWN

    @Before fun open() {
        // Two add-ons: the first one's source is with subtitles, the second one's is dubbed.
        LeXiaNuvio.streams = object : StreamRepository {
            override fun setLocalPluginSearchPaused(paused: Boolean) {}
            override fun getStreamsFromAllAddons(type: String, videoId: String, season: Int?, episode: Int?, forceRefresh: Boolean, priorityBingeGroup: String?, preferredPluginOnly: Boolean, continuePluginOnly: Boolean) =
                flowOf(NetworkResult.Success(listOf(AddonStreams("Imu", null, listOf(source("Vidmoly", "Türkçe Altyazı"))), AddonStreams("Diğer", null, listOf(source("Dizipal", "Türkçe Dublaj"))))))
            override suspend fun getCachedStreamsFromAllAddons(type: String, videoId: String, season: Int?, episode: Int?): List<AddonStreams>? = null
            override suspend fun getStreamsFromAddon(addon: Addon, type: String, videoId: String): NetworkResult<List<Stream>> = NetworkResult.Success(emptyList())
        }
        LeXiaSources.read = { given -> given.mapIndexed { i, g -> LeXiaSources.Row(i, g.name, emptyList(), "") }.sortedByDescending { "Dublaj" in given[it.at].description } }
        st = PlayerStage(Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF606870.toInt()) }, series = true, film = File(javaClass.getResource("/oynatma/uzun.mkv")!!.toURI()))
        assertTrue("the episode never played", st.plays())
        assertTrue(st.until(20_000) { st.now.isPlaying && !st.now.isBuffering && !st.now.showControls && st.exo?.volume == 1f })
    }

    @After fun close() { try { st.close() } finally { LeXiaNuvio.streams = before; LeXiaSources.read = null } }

    private fun source(name: String, sound: String) = st.source(name).copy(description = sound)
    private fun episode(s: Int, e: Int, title: String, released: String = "2024-01-0$e") = Video("tt0000001:$s:$e", title, released, null, season = s, episode = e, overview = null)
    private val all = listOf(episode(1, 1, "Bölüm 1"), episode(1, 2, "Eski Dost"), episode(2, 4, "Kapı"), episode(2, 5, "Kayıp Mektup"), episode(2, 6, "Dönüş"), episode(2, 7, "Son", "2199-01-01"))
    private fun answered() = shadowOf(st.page).run { Triple(resultCode, resultIntent?.getIntExtra(LeXiaPlayerActivity.RESULT_SEASON, -1), resultIntent?.getIntExtra(LeXiaPlayerActivity.RESULT_EPISODE, -1)) }

    /** The player took the first source of the first add-on: an episode watched dubbed went on with subtitles. */
    @Test fun theNextEpisodeIsTheBestSourceNotTheFirst() {
        st.next(episode(2, 6, "Dönüş"))
        st.state { it.copy(nextEpisode = NextEpisodeInfo("tt0000001:2:6", 2, 6, "Dönüş", null, null, "2024-01-06", true, null, null), chapters = emptyList()) } // (an episode without scenes: ⏭ is for the next one)
        st.key(KeyEvent.KEYCODE_MEDIA_NEXT)
        assertTrue("${st.now.postPlayMode}", st.until(12_000) { st.now.currentEpisode == 6 })
        assertEquals("Dizipal", st.now.currentStreamName)
    }

    private fun list() {
        st.event(PlayerEvent.OnShowEpisodesPanel)
        st.state { it.copy(isLoadingEpisodes = false, episodesError = null, episodesAll = all, episodesAvailableSeasons = listOf(1, 2), episodesSelectedSeason = 2, episodes = all.filter { v -> v.season == 2 }) }
        assertTrue(st.chosen(), st.until(4000) { st.chosen().startsWith("5 | 5. Bölüm") })
        assertTrue(st.chosen(), "Oynuyor" in st.chosen() && "Kayıp Mektup" in st.chosen())
    }

    /** The provider's page, a grey "Kapat" on grey; what was chosen came from the first source found, whatever its language. */
    @Test fun anEpisodeIsChosenFromTheList() {
        list()
        assertTrue("${st.texts().map { it.first }}", st.texts().none { it.first == "Kapat" })
        // Not out yet: said so, and nothing opens.
        st.key(DOWN); st.step(200); st.key(DOWN); st.step(200)
        assertTrue(st.chosen(), "Son" in st.chosen()); st.key(OK); st.step(600)
        assertFalse(st.page.isFinishing); assertTrue(st.now.showEpisodesPanel)
        // The other season with ◀; an episode of it opens from LeXia's source page, which knows the right source.
        st.key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue(st.chosen(), st.until(3000) { st.chosen().startsWith("1 | 1. Bölüm") })
        st.key(DOWN); st.step(200); assertTrue(st.chosen(), "Eski Dost" in st.chosen())
        st.key(OK)
        assertTrue(st.until(2000) { st.page.isFinishing })
        assertEquals(Triple(LeXiaPlayerActivity.RESULT_NEXT, 1, 2), answered())
    }

    /** The one playing chosen again: back to it. Geri closes the list too. */
    @Test fun theEpisodePlayingGoesOn() {
        list(); st.key(OK)
        assertTrue(st.until(2000) { !st.now.showEpisodesPanel }); assertFalse(st.page.isFinishing)
        list(); st.key(KeyEvent.KEYCODE_BACK)
        assertTrue(st.until(2000) { !st.now.showEpisodesPanel }); st.step(500); assertFalse(st.page.isFinishing)
    }

    /** ▶ on the card went ten seconds on in the film instead: "Jeneriği izle" stood there and the remote never came to it. */
    @Test fun theCreditsAreAPressAway() {
        val next = NextEpisodeInfo("tt0000001:2:6", 2, 6, "Dönüş", null, null, "2024-01-06", true, null, null)
        st.next(episode(2, 6, "Dönüş"))
        st.state { it.copy(nextEpisode = next, postPlayMode = PostPlayMode.AutoPlay(next, false, "Dizipal", 60), chapters = emptyList()) }
        assertTrue(st.chosen(), st.until(3000) { st.chosen().startsWith("İzle") })
        val at = st.exo!!.currentPosition
        st.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(st.chosen(), st.until(1500) { st.chosen().startsWith("Jeneriği izle") })
        st.key(KeyEvent.KEYCODE_DPAD_RIGHT); st.step(300)
        assertTrue("the last button: ▶ stays on it", st.chosen().startsWith("Jeneriği izle"))
        st.key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue(st.chosen(), st.until(1500) { st.chosen().startsWith("İzle") })
        assertTrue("the film was moved", st.exo!!.currentPosition - at in 0..6000)
        st.key(KeyEvent.KEYCODE_DPAD_RIGHT); st.until(1500) { st.chosen().startsWith("Jeneriği izle") }
        st.key(OK)
        assertTrue(st.until(2000) { st.now.postPlayMode == null })
        st.step(600)
        assertFalse(st.page.isFinishing); assertTrue(st.now.isPlaying); assertEquals(5, st.now.currentEpisode)
    }
}
