package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.Choreographer
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaPlaybackSecurity
import com.nuvio.tv.LeXiaPlayerActivity
import com.nuvio.tv.LeXiaWithheld
import kotlinx.coroutines.CoroutineDispatcher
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
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetAddress
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** 22 Aralık: the explanation of [com.nuvio.tv.LeXiaWithheld] from the player to the source page and "Son hata". */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class WithheldScreensTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val said = "example.com (HTTP 403)  ·  Güvenlik nedeniyle gönderilmeyen başlık: Cookie. Bu durum hataya neden olmuş olabilir."

    /** Compose's one queue for the main thread, shared by every screen and test of the process. */
    private val screenWork: Any by lazy {
        val main = Class.forName("androidx.compose.ui.platform.AndroidUiDispatcher").getDeclaredField("Main\$delegate").apply { isAccessible = true }.get(null) as Lazy<*>
        (main.value as CoroutineContext)[ContinuationInterceptor]!!
    }

    private fun screenField(name: String) = screenWork.javaClass.getDeclaredField(name).apply { isAccessible = true }

    /**
     * Between two tests Robolectric empties the main thread's queue. When a test ends with screen work
     * still to run (a film that played), the call that would run it is lost while Compose goes on
     * believing it is on its way: no later screen of the process runs anything, and the player here
     * asked no site at all. That one lost call is made here. (In an app the queue is never emptied.)
     */
    @Before @After fun runTheScreenWorkLostBetweenTests() {
        (screenField("dispatchCallback").get(screenWork) as Choreographer.FrameCallback).doFrame(System.nanoTime())
    }

    private fun settle(ms: Long, until: () -> Boolean = { false }) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !until()) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            Thread.sleep(50)
        }
    }

    private fun server(answer: (RecordedRequest) -> MockResponse) = MockWebServer().apply {
        dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = answer(request) }
        start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @Test fun screenWorkLostByAnEarlierTestStillRuns() {
        // As an earlier test leaves it: work waits, its call was dropped, and Compose counts on it.
        screenField("scheduledTrampolineDispatch").set(screenWork, true)
        var ran = 0
        (screenWork as CoroutineDispatcher).dispatch(EmptyCoroutineContext, Runnable { ran++ })
        settle(200)
        assertEquals("the fault this test is about is gone: the hook may go too", 0, ran)
        runTheScreenWorkLostBetweenTests()
        assertEquals(1, ran)
        (screenWork as CoroutineDispatcher).dispatch(EmptyCoroutineContext, Runnable { ran++ })
        settle(200)
        assertEquals("later work does not run", 2, ran)
    }

    /** The real player opens [path] of a home site that leads to another one; what it answers the source page. */
    private fun failed(status: Int): Intent {
        lateinit var film: String
        var opening = false
        var oldNote: Boolean? = null
        val cdn = server { MockResponse().setResponseCode(if (opening) status else 403) }
        val home = server {
            // The player's first question, before any answer of its own: what is still noted is an older opening's.
            if (opening && oldNote == null) oldNote = LeXiaWithheld.of(film) != null
            MockResponse().setResponseCode(302).setHeader("Location", "http://127.0.0.1:${cdn.port}/film.mp4?token=gizli-adres")
        }
        film = "http://localhost:${home.port}/film$status.mp4"
        val cookie = mapOf("Cookie" to "sid=gizli-deger")
        LeXiaPlaybackSecurity.httpClient(cookie).newCall(okhttp3.Request.Builder().url(film).build()).execute().close()
        assertNotNull("no older note to begin with", LeXiaWithheld.of(film))
        val before = cdn.requestCount
        opening = true
        val intent = LeXiaPlayerActivity.intent(
            app, streamUrl = film, title = "Film", contentId = "tt1", contentType = "movie",
            videoId = "tt1", season = null, episode = null, episodeTitle = null, year = "2008", backdrop = null,
            streamName = "Kaynak", addonName = "Eklenti", headers = cookie
        )
        try {
            ActivityScenario.launchActivityForResult<LeXiaPlayerActivity>(intent).use { scenario ->
                // Off a TV the video engine never gets as far as its error message: the page's real
                // player asks both sites, and the message it would give is given here.
                settle(20_000) { cdn.requestCount > before }
                assertTrue("the player did not ask", cdn.requestCount > before)
                assertEquals("an older opening's note reached this one", false, oldNote)
                settle(300)
                scenario.onActivity { a ->
                    val answer = LeXiaPlayerActivity::class.java.declaredMethods.first { it.name == "answer" }.apply { isAccessible = true }
                    answer.invoke(a, LeXiaPlayerActivity.RESULT_FAILED, null, null, null, -1, "HTTP $status [ERROR_CODE_IO_BAD_HTTP_STATUS]")
                }
                return scenario.result.resultData
            }
        } finally { cdn.shutdown(); home.shutdown() }
    }

    @Test fun thePlayerTellsTheSourcePage() {
        val told = failed(403)
        assertEquals("127.0.0.1 (HTTP 403)  ·  Güvenlik nedeniyle gönderilmeyen başlık: Cookie. Bu durum hataya neden olmuş olabilir.", told.getStringExtra(LeXiaPlayerActivity.RESULT_WITHHELD))
        assertFalse(told.extras!!.keySet().any { "gizli" in told.extras!!.getString(it).orEmpty() })
    }

    @Test fun aMissingFileIsNotBlamedOnTheRule() {
        assertNull(failed(404).getStringExtra(LeXiaPlayerActivity.RESULT_WITHHELD))
    }

    private class Page(val status: String, val row: String?, val siteBlamed: Boolean, val curtain: Any?, val auto: String)

    private fun back(withheld: Boolean): Page {
        val film = Pick(
            title = "Film", meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
            imdb = 7.9, year = "2026", genres = emptyList(), runtime = 100, id = 1, imdbId = "tt1"
        )
        val intent = Intent(app, MediaSourcePickerActivity::class.java).putExtra("media.pick", film.toJson().toString())
        val stream = MediaStream("Eklenti", "Kaynak", "", "https://example.com/film.mp4", emptyMap(), emptyList())
        var page: Page? = null
        ActivityScenario.launch<MediaSourcePickerActivity>(intent).use { scenario ->
            settle(300)
            scenario.onActivity { a ->
                fun field(name: String) = MediaSourcePickerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
                field("playing").set(a, stream)
                val data = Intent().putExtra(LeXiaPlayerActivity.RESULT_REASON, "HTTP 403 [ERROR_CODE_IO_BAD_HTTP_STATUS]")
                if (withheld) data.putExtra(LeXiaPlayerActivity.RESULT_WITHHELD, said).putExtra(LeXiaPlayerActivity.RESULT_WITHHELD_SHORT, "example.com (HTTP 403)")
                val request = MediaSourcePickerActivity::class.java.declaredFields.first { it.name == "REQUEST_PLAY" }.apply { isAccessible = true }.getInt(null)
                MediaSourcePickerActivity::class.java.getDeclaredMethod("onActivityResult", Int::class.java, Int::class.java, Intent::class.java)
                    .apply { isAccessible = true }.invoke(a, request, LeXiaPlayerActivity.RESULT_FAILED, data)
                page = Page(
                    field("lastFailure").get(a) as String, (field("failed").get(a) as Map<*, *>)[stream.url] as String?,
                    (field("failedSites").get(a) as Collection<*>).isNotEmpty(), field("nextTry").get(a), field("auto").get(a).toString()
                )
            }
            settle(1_500) { WithheldRecord.exists(app) }
        }
        return page!!
    }

    @Test fun theSourcePageSaysItAndKeepsItAndDoesNothingElseDifferently() {
        val before = back(withheld = false)
        assertEquals("Kaynağın bağlantı süresi dolmuş", before.status)
        assertNull(WithheldRecord.read(app))
        val now = back(withheld = true)
        assertEquals(said, now.status)
        assertEquals("example.com (HTTP 403)", now.row)
        assertTrue(WithheldRecord.read(app)!!.endsWith(said))
        assertTrue(before.siteBlamed && now.siteBlamed)
        assertEquals(before.auto, now.auto)
        assertEquals(before.curtain, now.curtain)
    }

    @Test fun sonHataShowsIt() {
        WithheldRecord.write(app, said)
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            settle(500)
            scenario.onActivity { a ->
                SettingsActivity::class.java.getDeclaredMethod("showCrash").apply { isAccessible = true }.invoke(a)
            }
            settle(500)
            val shown = org.robolectric.shadows.ShadowDialog.getLatestDialog()?.window?.decorView
            val texts = ArrayList<String>()
            fun walk(v: android.view.View?) { if (v is TextView) texts += v.text.toString(); (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).forEach { walk(g.getChildAt(it)) } } }
            walk(shown)
            scenario.onActivity { walk(it.window.decorView) }
            assertTrue("$texts", texts.any { said in it })
        }
    }
}
