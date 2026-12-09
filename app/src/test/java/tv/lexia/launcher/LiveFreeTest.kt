package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaLiveSources
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Free-to-air streams: a quiet last way of a channel already in the list, never a card or a source shown. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiveFreeTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun stream(url: String) = MediaStream("x", "x", "", url, emptyMap(), emptyList())

    @Before fun setUp() {
        LiveTv.forgetForTest()
        LiveTv.OpenGate.done()
        Prefs(app).livePortal = "http://portal.test:8080/c/"
        Prefs(app).liveMac = "00:1A:79:00:00:01"
        Prefs(app).liveWorked = ""
        File(app.filesDir, "live_tv.json").delete()
        File(app.filesDir, "live_portal.json").delete()
        LiveTv.sourcesForTest = {
            LiveTv.Sources(
                {
                    LiveTv.PortalAnswer(
                        emptyList(),
                        listOf(
                            Stalker.Channel("1", "TR: TRT 1 HD", 1, "ffrt http://x/ch/1", "", ""),
                            Stalker.Channel("2", "TR: NOW", 2, "ffrt http://x/ch/2", "", "")
                        )
                    )
                },
                { emptyList() },
                { listOf(LeXiaLiveSources.Channel("a", "ProvA", "k1", "TRT 1", "", "")) },
                free = {
                    listOf(
                        LiveFree.Stream("TRT 1", "http://free/trt1.m3u8"),
                        LiveFree.Stream("NOW TV", "http://free/now.m3u8"),
                        LiveFree.Stream("Kanal Yok", "http://free/yok.m3u8")
                    )
                }
            )
        }
        LiveTv.linkForTest = { null }
        LiveTv.streamsForTest = { s -> listOf(stream("http://prov/${s.label}")) }
        LiveTv.load(app)
    }

    @After fun tearDown() {
        LiveTv.sourcesForTest = null
        LiveTv.linkForTest = null
        LiveTv.streamsForTest = null
        LiveTv.OpenGate.done()
    }

    @Test fun parseKeepsFreeChannelsOnly() {
        val got = LiveFree.parse(
            """
            #EXTM3U
            #EXTINF:-1 tvg-id="TRT1.tr",TRT 1 (1440p)
            https://a/trt1.m3u8
            #EXTINF:-1,beIN Sports 1 Turk (1080p)
            https://a/bein.m3u8
            #EXTINF:-1,Show TV (1080p) [Geo-blocked]
            #EXTVLCOPT:http-referrer=https://show/
            https://a/show.m3u8
            #EXTINF:-1,Kanal D (1080p) [Not 24/7]
            https://a/kanald.m3u8
            """.trimIndent()
        )
        assertEquals(listOf("TRT 1", "Kanal D"), got.map { it.name })
        assertEquals("https://a/kanald.m3u8", got[1].url)
    }

    @Test fun freeIsNeverACardOrAShownSource() {
        val list = LiveTv.cached(app).ifEmpty { LiveTv.load(app) }
        assertEquals(2, list.size)
        assertNull(list.firstOrNull { it.name.contains("Yok") })
        val trt = list.first { it.name.contains("TRT") }
        assertFalse(LiveFree.LABEL in LiveTv.sourceNames(trt))
        val now = list.first { it.name.contains("NOW") }
        // NOW is only on the subscription: the free stream must not put it in the add-ons' section.
        assertFalse(LiveTv.inSection(now, LiveTv.ADDONS))
        assertTrue(now.sources.any { LiveTv.isFree(it) })
    }

    @Test fun freeStreamIsTheLastWay() {
        val trt = LiveTv.load(app).first { it.name.contains("TRT") }
        val labels = ArrayList<String>()
        var attempt = 0
        while (labels.size < 5) {
            val c = LiveTv.candidate(app, trt.key, attempt) ?: break
            labels.add(c.label)
            attempt = com.nuvio.tv.LeXiaLive.nextAttempt(attempt, c)
        }
        assertEquals(listOf("ProvA", LiveFree.LABEL), labels)
    }
}
