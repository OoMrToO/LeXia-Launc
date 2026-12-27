package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaNuvio
import com.nuvio.tv.data.repository.LeXiaProgress
import com.nuvio.tv.ui.screens.player.PlayerViewModel
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * "Devam et" played the episode from its beginning behind the dark opening, then jumped (TV, 22
 * Aralık): a player built anew while opening must be given its place before it loads anything, not
 * once it is ready. The site here never answers, so nothing is ever ready.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ResumeStartTest {
    private val site = MockWebServer()
    private val place = 600_000L
    private lateinit var viewModel: PlayerViewModel

    @Before fun open() {
        Thread.setDefaultUncaughtExceptionHandler { _, t -> thrown.add(t) }
        site.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
        }
        site.start()
        val kept = object : LeXiaProgress {
            override fun positionMs(key: String) = place
            override fun durationMs(key: String) = 3_000_000L
            override fun save(key: String, positionMs: Long, durationMs: Long, creditsMs: Long) = false
            override fun finished(key: String) = Unit
        }
        viewModel = LeXiaNuvio.playerViewModel(
            ApplicationProvider.getApplicationContext(),
            mapOf(
                "streamUrl" to site.url("/bolum.mkv").toString(), "title" to "Dizi", "contentName" to "Dizi",
                "contentId" to "tt0903747", "contentType" to "series", "videoId" to "tt0903747:1:1",
                "season" to "1", "episode" to "1"
            ),
            kept
        )
    }

    @After fun close() {
        Thread.setDefaultUncaughtExceptionHandler(before)
        runCatching { viewModel.exoPlayer?.release() }
        runCatching { site.shutdown() }
        PlayerStores.forget()
    }

    private fun until(what: () -> Boolean) {
        val end = System.currentTimeMillis() + 40_000
        while (!what() && System.currentTimeMillis() < end) {
            val from = System.currentTimeMillis()
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            Thread.sleep(20)
            rounds++
            longest = maxOf(longest, System.currentTimeMillis() - from)
        }
    }

    private var rounds = 0
    private var longest = 0L

    /** Where the opening stood: once in pr-build (23 Aralık) the player never came, and nothing told why. */
    private fun stood() = viewModel.uiState.value.let {
        "error=${it.error}, step=${it.loadingMessage}, engine=${it.internalPlayerEngine}, $rounds rounds, the longest $longest ms, waiting: " +
            Thread.getAllStackTraces().filterKeys { t -> t.name.startsWith("DefaultDispatcher") }.values
                .mapNotNull { at -> at.firstOrNull { l -> "nuvio" in l.className || "datastore" in l.className }?.toString() }.distinct() +
            ", thrown: ${thrown.map { t -> android.util.Log.getStackTraceString(t).take(1500) }}, last said: " +
            org.robolectric.shadows.ShadowLog.getLogs().takeLast(25).joinToString("\n") { l -> "${l.tag}: ${l.msg.take(200)} ${l.throwable ?: ""}" }
    }

    /** An error no one catches ends the opening without a word: kept for [stood]. */
    private val thrown = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
    private val before = Thread.getDefaultUncaughtExceptionHandler()

    // Internal to the player module, so reached by name (name$nuvio_…).
    private fun buildAgain(fromMs: Long) {
        val controller = PlayerViewModel::class.java.methods.first { it.name.startsWith("getController") }.invoke(viewModel)
        Class.forName("com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerObserversKt").declaredMethods
            .first { it.name.startsWith("scheduleDeferredPlayerReinitialize") && !it.name.contains("default") }
            .invoke(null, controller, fromMs, false, false) // clearResumeProgress, startPaused
    }

    @Test fun everyPlayerStartsAtItsPlace() {
        viewModel.startInitialPlaybackIfNeeded()
        until { viewModel.exoPlayer?.currentMediaItem != null }
        val first = viewModel.exoPlayer
        if (first == null) fail("the player never came: ${stood()}")
        assertEquals("the first player", place, first!!.currentPosition)

        // The site was slow to answer: the player is built anew, and goes on from where it was.
        buildAgain(place + 5_000L)
        until { viewModel.exoPlayer.let { it != null && it !== first && it.currentMediaItem != null } }
        assertEquals("the player built anew", place + 5_000L, viewModel.exoPlayer!!.currentPosition)
    }
}
