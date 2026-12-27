package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaNuvio
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.repository.StreamRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.map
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
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Kullanıcı, 27 Aralık: "keşfette filmi izleye basınca kaynak sayfası uzun süre kaynak aranıyorda kalıyor, ekran
 * donmuş gibi görünüyor". The page says the search goes on, and a film left behind does not hold the next one up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SearchWaitTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val before = LeXiaNuvio.streams
    private val found = java.util.concurrent.ConcurrentHashMap<String, MutableSharedFlow<List<Stream>?>>()
    private fun answers(id: String) = found.getOrPut(id) { MutableSharedFlow(replay = 8) }

    @Before fun setUp() {
        app.getSharedPreferences("media_addons", Application.MODE_PRIVATE).edit().putString("installed_v1",
            """[{"url":"http://127.0.0.1:9","id":"test","name":"Test","types":["movie"],"resources":["stream"],"enabled":true}]""").commit()
        LeXiaNuvio.streams = object : StreamRepository {
            override fun setLocalPluginSearchPaused(paused: Boolean) = Unit
            override fun getStreamsFromAllAddons(
                type: String, videoId: String, season: Int?, episode: Int?, forceRefresh: Boolean,
                priorityBingeGroup: String?, preferredPluginOnly: Boolean, continuePluginOnly: Boolean
            ): Flow<NetworkResult<List<AddonStreams>>> = answers(videoId).takeWhile { it != null }.map { all ->
                NetworkResult.Success(all!!.groupBy { it.addonName }.map { (site, of) -> AddonStreams(site, null, of) })
            }
            override suspend fun getCachedStreamsFromAllAddons(type: String, videoId: String, season: Int?, episode: Int?): List<AddonStreams>? = null
            override suspend fun getStreamsFromAddon(addon: Addon, type: String, videoId: String): NetworkResult<List<Stream>> = NetworkResult.Success(emptyList())
        }
    }

    @After fun tearDown() { LeXiaNuvio.streams = before }

    private fun source(site: String) = Stream(
        name = "$site - 1080p", title = "Film dublaj", description = null, url = "http://127.0.0.1:9/$site.mp4", ytId = null, infoHash = null,
        fileIdx = null, externalUrl = null, addonName = site, addonLogo = null, behaviorHints = null
    )

    private fun search(id: String, quiet: Boolean) = CompletableFuture.supplyAsync { NuvioSearch.streams(app, "movie", id, null, null, quiet = quiet) { } }

    @Test fun aFilmLeftBehindIsNoLongerWaitedFor() {
        answers("tt7000001").tryEmit(listOf(source("SiteA")))
        val left = search("tt7000001", quiet = true)
        Thread.sleep(400)
        assertFalse("its other sites are still asked", left.isDone)
        val now = search("tt7000002", quiet = false)
        assertEquals("half a search is not kept", 0, left.get(5, TimeUnit.SECONDS).size)
        answers("tt7000002").apply { tryEmit(listOf(source("SiteB"))); tryEmit(null) }
        assertEquals(listOf("SiteB"), now.get(5, TimeUnit.SECONDS).map { it.addonName })
    }

    /** One made ahead does not take the turn of the one on screen; the same film's own is joined, not dropped. */
    @Test fun aSearchMadeAheadDropsNothing() {
        val now = search("tt7000003", quiet = false)
        Thread.sleep(300)
        val ahead = search("tt7000004", quiet = true)
        val same = search("tt7000003", quiet = false)
        Thread.sleep(300)
        assertFalse(now.isDone)
        answers("tt7000003").apply { tryEmit(listOf(source("SiteC"))); tryEmit(null) }
        assertEquals(1, now.get(5, TimeUnit.SECONDS).size)
        assertEquals(1, same.get(5, TimeUnit.SECONDS).size)
        answers("tt7000004").tryEmit(null)
        ahead.get(5, TimeUnit.SECONDS)
    }

    @Test fun thePageCountsWhileNothingComes() {
        val film = Pick(
            title = "Deneme Filmi", meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
            imdb = 7.0, year = "2024", genres = listOf("Dram"), runtime = 120, id = 700_009, imdbId = "tt7000009"
        )
        val page = Robolectric.buildActivity(MediaSourcePickerActivity::class.java,
            Intent(app, MediaSourcePickerActivity::class.java).putExtra("media.pick", film.toJson().toString()))
        page.setup()
        fun line() = MediaSourcePickerActivity::class.java.getDeclaredField("status").apply { isAccessible = true }.get(page.get()).let { (it as TextView).text.toString() }
        fun passes(seconds: Long) = repeat((seconds * 10).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)); if (it % 10 == 0) Thread.sleep(10) }
        try {
            val end = System.currentTimeMillis() + 15_000
            while ("aranıyor" !in line() && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(20) }
            assertEquals("Film kaynakları aranıyor…", line())
            passes(6)
            val first = line()
            assertTrue(first, Regex("Film kaynakları aranıyor  ·  \\d+ sn").matches(first))
            passes(2)
            assertTrue("it counts on", line() != first)
            passes(16)
            assertTrue(line(), line().startsWith("Henüz kaynak çıkmadı, arama sürüyor  ·  "))
            // Behind another page it stands still.
            page.pause()
            val then = line()
            passes(5)
            assertEquals(then, line())
            page.resume()
            passes(1)
            assertTrue("and goes on", line() != then)
            answers("tt7000009").apply { tryEmit(listOf(source("SiteD"))); tryEmit(null) }
            val by = System.currentTimeMillis() + 15_000
            while (" sn" in line() && System.currentTimeMillis() < by) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(20) }
            assertFalse(line(), " sn" in line())
        } finally {
            page.get().finish()
            page.pause().stop().destroy()
        }
    }
}
