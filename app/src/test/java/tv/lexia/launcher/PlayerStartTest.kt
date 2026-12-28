package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.view.KeyEvent
import com.nuvio.tv.LeXiaPlayerActivity
import com.nuvio.tv.LeXiaRescue
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.repository.LeXiaLeft
import com.nuvio.tv.data.repository.LeXiaProgress
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.ui.screens.player.PlayerEvent
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * However a source fails (gone, silent, another film's file), whoever chose it (LeXia or the viewer) and whenever (as
 * the player opens, in the middle of a film, in the next episode): the screen never waits without an end, and the
 * source told of is the one that failed (28 Aralık). The real player with real servers; the player's own waits run on
 * the wall's clock, so that one is read.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class, shadows = [RaceToPlayerTest.Speaker::class, PlayerStage.OtherEngine::class])
class PlayerStartTest {
    private lateinit var st: PlayerStage
    private val web = MockWebServer()
    private val line = PlayerStage.Line()

    @After fun close() {
        LeXiaRescue.options = null
        LeXiaPlayerActivity.progress = null
        if (::st.isInitialized) st.close()
        runCatching { web.shutdown() }
    }

    private fun gone(code: Int = 404): String {
        web.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(code) }
        web.start()
        return web.url("/film.mkv").toString()
    }

    private fun open(address: String? = null, byHand: Boolean = false, series: Boolean = false, within: Long = 60_000, minutes: Int = 0) {
        st = PlayerStage(Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888), series = series, film = File(javaClass.getResource("/oynatma/uzun.mkv")!!.toURI()), line = line) {
            address?.let { putExtra("streamUrl", it) }
            putExtra(LeXiaPlayerActivity.EXTRA_QUICK_FAIL, "$within")
            if (byHand) putExtra(LeXiaPlayerActivity.EXTRA_RESCUE, LeXiaPlayerActivity.RESCUE_MANUAL)
            if (minutes > 0) putExtra(LeXiaPlayerActivity.EXTRA_EXPECT_MIN, "$minutes")
        }
    }

    private fun answer(name: String) = shadowOf(st.page).resultIntent?.getStringExtra(name)
    private fun reason() = answer(LeXiaPlayerActivity.RESULT_REASON)
    private fun card() = st.texts().any { it.first == "Başka kaynak" }
    /** [ms] of the wall's clock go by. */
    private fun pass(ms: Long) { val end = System.nanoTime() + ms * 1_000_000; while (System.nanoTime() < end) st.step(100) }

    // ---------- As the player opens ----------

    /** It waited out the whole time (25 s) on a source that had said "gone" in the first second, and nobody was told so. */
    @Test fun aSourceThatIsGoneIsLeftAtOnce() {
        val dead = gone()
        open(dead)
        assertTrue("still ${st.now.internalPlayerEngine}, error ${st.now.error}", st.until(6_000) { st.page.isFinishing })
        assertEquals(LeXiaPlayerActivity.RESULT_FAILED, shadowOf(st.page).resultCode)
        assertEquals("Kaynak bu dosyayı kaldırmış", PlayFailure.of(reason(), online = true).text)
        assertEquals("the other engine would find nothing there either", InternalPlayerEngine.EXOPLAYER, st.now.internalPlayerEngine)
        assertNull("it is the one it was opened with", answer("lexia.player.onUrl"))
    }

    /** The viewer's own choice: told why, and it stays until they decide. */
    @Test fun aSourceChosenByHandSaysWhyAndWaits() {
        open(gone(), byHand = true, within = 6_000)
        assertTrue("error ${st.now.error}", st.until(5_000) { card() })
        pass(8_000)
        assertFalse("closed under the viewer: ${reason()}", st.page.isFinishing)
        assertTrue(card())
        st.key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(st.until(2_000) { st.page.isFinishing })
        assertEquals("Kaynak bu dosyayı kaldırmış", PlayFailure.of(reason(), online = true).text)
    }

    /** What came is no film: the other engine has its try, and what it says is heard (its errors were kept from everyone). */
    @Test fun theOtherEnginesWordIsHeard() {
        web.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setHeader("Content-Type", "video/mp4").setBody("yok ".repeat(5_000)) }
        web.start()
        open(web.url("/film.mp4").toString(), byHand = true)
        assertTrue("it had no try: ${st.now.error}", st.until(8_000) { st.now.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER })
        pass(500)
        assertEquals(false, st.said("getStartupEngineFailoverTriggered"))
        assertEquals("and it does not go back to the one that could not", false, st.said("getAutoSwitchInternalPlayerOnErrorEnabled"))
    }

    /** Chosen in the player at the last moment: it was closed with the time of the one before. */
    @Test fun anotherSourceHasItsOwnTime() {
        line.kept = 0..100_000_000
        val from = System.nanoTime()
        open(within = 9_000)
        while (System.nanoTime() - from < 7_000_000_000) st.step(100)
        assertFalse(st.page.isFinishing)
        st.event(PlayerEvent.OnShowSourcesPanel); pass(300)
        st.event(PlayerEvent.OnSourceStreamSelected(st.source("yeni")))
        pass(4_500)
        assertFalse("closed with the first one's time", st.page.isFinishing)
        assertTrue("it waited for ever", st.until(8_000) { st.page.isFinishing })
        assertEquals(LeXiaPlayerActivity.REASON_TIMEOUT, reason())
        assertEquals(st.source("yeni").url, answer("lexia.player.onUrl"))
    }

    /** The viewer reads the list of sources: it does not close under them. */
    @Test fun nothingClosesWhileTheViewerChooses() {
        line.kept = 0..100_000_000
        open(within = 4_000)
        st.event(PlayerEvent.OnShowSourcesPanel)
        pass(6_000)
        assertFalse(st.page.isFinishing)
        st.event(PlayerEvent.OnDismissSourcesPanel)
        assertTrue("it waited for ever", st.until(8_000) { st.page.isFinishing })
    }

    // ---------- Another film's file ----------

    @Test fun aFileOfAnotherLengthIsLeft() {
        open(minutes = 20)
        st.plays()
        assertTrue(st.until(6_000) { st.page.isFinishing })
        assertEquals(LeXiaPlayerActivity.REASON_WRONG, reason())
    }

    /** The list's length may be the wrong one: what the viewer chose plays. */
    @Test fun aFilmChosenByHandPlaysWhateverItsLength() {
        open(byHand = true, minutes = 20)
        assertTrue(st.plays())
        pass(7_000)
        assertFalse("closed: ${reason()}", st.page.isFinishing)
    }

    // ---------- In the middle ----------

    /** A wheel for ever: the time ran only until the first film had begun. */
    @Test fun aDeadSourceChosenInTheMiddleSaysSo() {
        val dead = gone()
        open()
        assertTrue(st.plays())
        pass(1_500)
        st.event(PlayerEvent.OnShowSourcesPanel); pass(200)
        st.event(PlayerEvent.OnSourceStreamSelected(st.source("olu").copy(url = dead)))
        assertTrue("engine ${st.now.internalPlayerEngine}, error ${st.now.error}", st.until(8_000) { card() })
        assertFalse(st.page.isFinishing)
        st.key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(st.until(2_000) { st.page.isFinishing })
        assertEquals(dead, answer("lexia.player.onUrl"))
        assertFalse("the picture the first one had is not this one's", shadowOf(st.page).resultIntent.hasExtra(LeXiaPlayerActivity.RESULT_HEIGHT))
    }

    /** The other engine has it, and the fault is gone from the screen. */
    private fun taken() {
        val was = LinkedHashSet<String>()
        val ok = st.until(3_000) {
            st.now.let { was += "${it.internalPlayerEngine} ${it.error} ${it.loadingMessage} ${st.exo?.playbackState} ${st.page.isFinishing}"; it.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER && it.error == null }
        }
        assertTrue("it stood there: $was", ok)
    }

    /** The file's reader broke, and the other engine took the film; the next source has the same right. */
    @Test fun everySourceHasTheOtherEngineOnce() {
        open()
        assertTrue(st.plays())
        fun breaks() = st.state { it.copy(error = "Unexpected ArrayIndexOutOfBoundsException: length=4") }
        breaks()
        taken()
        st.state { it.copy(internalPlayerEngine = InternalPlayerEngine.EXOPLAYER) }
        st.event(PlayerEvent.OnSourceStreamSelected(st.source("yeni")))
        assertTrue(st.until(3_000) { st.now.currentStreamUrl == st.source("yeni").url }); pass(500)
        st.state { it.copy(internalPlayerEngine = InternalPlayerEngine.EXOPLAYER) }; pass(200)
        breaks()
        taken()
    }

    /** The next source breaks in the very same words before the page was drawn again: no other fault to be seen, and it stood there. */
    @Test fun theSameWordsOfTheNextSourceAreItsOwn() {
        open()
        assertTrue(st.plays()); pass(300)
        fun breaks() = st.state { it.copy(error = "Unexpected ArrayIndexOutOfBoundsException: length=4", internalPlayerEngine = InternalPlayerEngine.EXOPLAYER) }
        breaks()
        taken()
        st.event(PlayerEvent.OnSourceStreamSelected(st.source("yeni")))
        breaks()
        taken()
    }

    /** Chosen while the engine was being changed: the page shows the picture of the one that plays. */
    @Test fun thePageNamesTheEngineThatPlays() {
        open()
        assertTrue(st.plays()); pass(300)
        st.tell("setCurrentInternalPlayerEngine", InternalPlayerEngine.MVP_PLAYER)
        st.state { it.copy(internalPlayerEngine = InternalPlayerEngine.MVP_PLAYER) }
        assertTrue(st.until(3_000) { st.now.internalPlayerEngine == InternalPlayerEngine.EXOPLAYER })
        assertEquals("and it is the one asked for the place", InternalPlayerEngine.EXOPLAYER, st.said("getCurrentInternalPlayerEngine"))
        assertNotNull(st.exo)
    }

    /** The player could not be made at all: the other engine still has its try, once. */
    @Test fun theOtherEngineTriesWhatThePlayerCannotBegin() {
        open(byHand = true)
        assertTrue(st.plays())
        st.tell("setLastPlaybackIssueError", com.nuvio.tv.data.repository.PlaybackIssueErrorInput("olmadı", null, null, null, null, null, null))
        st.state { it.copy(error = "olmadı") }
        assertTrue(st.until(3_000) { st.now.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER })
    }

    // ---------- What LeXia hears ----------

    private class Kept : LeXiaProgress {
        val plays = mutableListOf<LeXiaLeft>()
        val delays = HashMap<String, Int>()
        override fun positionMs(key: String) = 0L
        override fun durationMs(key: String) = 0L
        override fun save(key: String, positionMs: Long, durationMs: Long, creditsMs: Long) = false
        override fun finished(key: String) = Unit
        override fun plays(now: LeXiaLeft) { plays += now }
        override fun subtitleDelayMs(url: String): Int? = delays[url]
    }

    private fun goOnTo(name: String) {
        st.event(PlayerEvent.OnSourceStreamSelected(st.source(name)))
        assertTrue(st.until(10_000) { st.exo?.let { it.playbackState == 3 && it.currentMediaItem?.localConfiguration?.uri.toString() == st.source(name).url } == true })
        st.firstFrame()
        assertTrue(st.until(5_000) { st.now.isPlaying && !st.now.isBuffering && !st.now.showLoadingOverlay })
    }

    /** What plays now is told as it changes, not only as the player is left. */
    @Test fun theSourceThatPlaysIsTold() {
        val kept = Kept(); LeXiaPlayerActivity.progress = kept
        open(); assertTrue(st.plays()); pass(300)
        goOnTo("yeni"); pass(300)
        assertEquals(listOf(false, true), kept.plays.map { it.changed })
        assertEquals(st.source("yeni").url, kept.plays.last().url)
    }

    /** A site's own subtitle timing went on to another site's copy, and was then kept as that one's. */
    @Test fun aSitesSubtitleTimingStaysWithIt() {
        val kept = Kept(); LeXiaPlayerActivity.progress = kept
        open(); assertTrue(st.plays())
        fun words() = st.state { it.copy(selectedAddonSubtitle = com.nuvio.tv.domain.model.Subtitle("x", "http://127.0.0.1:9/x.srt", "tr", "Deneme", null)) }
        val first = st.now.currentStreamUrl!!
        kept.delays[first] = 700
        words()
        assertTrue("${st.now.subtitleDelayMs}", st.until(6_000) { st.now.subtitleDelayMs == 700 })
        kept.delays[st.source("yeni").url!!] = 0
        goOnTo("yeni"); words()
        assertTrue("${st.now.subtitleDelayMs}", st.until(6_000) { st.now.subtitleDelayMs == 0 })
    }

    /** Set for the first source and carried over: it says nothing of the second one's site. */
    @Test fun aTimingCarriedOverIsNotTheNewSites() {
        open(); assertTrue(st.plays())
        fun words() = st.state { it.copy(selectedAddonSubtitle = com.nuvio.tv.domain.model.Subtitle("x", "http://127.0.0.1:9/x.srt", "tr", "Deneme", null)) }
        words(); pass(300)
        st.event(PlayerEvent.OnAdjustSubtitleDelay(1_000, showOverlay = false))
        goOnTo("yeni"); words(); pass(500)
        st.page.onBackPressedDispatcher.onBackPressed()
        st.until(1_000) { st.page.isFinishing }
        if (!st.page.isFinishing) { st.key(KeyEvent.KEYCODE_BACK); st.until(3_000) { st.page.isFinishing } }
        val data = shadowOf(st.page).resultIntent
        assertNotNull(data)
        assertFalse(data.hasExtra(LeXiaPlayerActivity.RESULT_SUB_DELAY))
    }

    // ---------- The next episode ----------

    /** It went on in the player to an episode whose source is gone: said (or replaced) there, and LeXia hears which episode it was. */
    @Test fun aDeadNextEpisodeIsToldAsThatEpisode() {
        val dead = gone()
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        LeXiaRescue.options = { _, _ -> asked += LeXiaRescue.at; emptyList() }
        open(series = true); assertTrue(st.plays()); pass(500)
        val six = Video("tt0000001:2:6", "Dönüş", "2024-01-06", null, season = 2, episode = 6, overview = null)
        st.next(six)
        st.state { it.copy(episodes = listOf(six), episodeStreamsForVideoId = six.id, episodeStreamsSeason = 2, episodeStreamsEpisode = 6, episodeStreamsTitle = "Dönüş") }
        st.event(PlayerEvent.OnEpisodeStreamSelected(st.source("olu").copy(url = dead)))
        assertTrue("engine ${st.now.internalPlayerEngine}, error ${st.now.error}", st.until(8_000) { card() })
        assertEquals(6, st.now.currentEpisode)
        st.until(10_000) { asked.isNotEmpty() }
        assertTrue("asked for sources of $asked", asked.all { it == "2:6" })
        st.key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(st.until(2_000) { st.page.isFinishing })
        assertEquals("tt0000001:2:6", answer("lexia.player.at"))
        assertEquals(dead, answer("lexia.player.onUrl"))
    }
}
