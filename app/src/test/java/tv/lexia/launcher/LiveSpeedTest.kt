package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaLiveSources
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Canlı TV with a big subscription (5,000 channels, 2,000 add-on ones, the free list): the list is
 * made, kept and read back fast and without filling memory; a place that hangs or breaks does not
 * hold the others back. Limits are wide (a slow test machine), they catch a change that makes it
 * many times slower.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiveSpeedTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private val portal = LiveTv.PortalAnswer(
        (1..40).map { Stalker.Genre("$it", "Kategori $it") },
        (1..5000).map { Stalker.Channel("$it", "TR: Kanal K$it HD", it, "ffrt http://x/ch/$it", "", "${it % 40 + 1}") }
    )
    private val addons = (1..2000).map { LeXiaLiveSources.Channel("p", "ProvA", "k$it", "Kanal K${it * 2}", "", "Spor") }
    private val free = (1..224).map { LiveFree.Stream("Kanal K${it * 3}", "http://free/$it.m3u8") }

    @Before fun setUp() {
        LiveTv.forgetForTest()
        Prefs(app).livePortal = "http://portal.test:8080/c/"
        Prefs(app).liveMac = "00:1A:79:00:00:01"
        File(app.filesDir, "live_tv.json").delete()
        File(app.filesDir, "live_portal.json").delete()
    }

    @After fun tearDown() {
        LiveTv.sourcesForTest = null
        LiveTv.sourceWaitMs = 90_000L
    }

    private fun usedMb(): Long {
        val r = Runtime.getRuntime()
        repeat(3) { System.gc(); Thread.sleep(50) }
        return (r.totalMemory() - r.freeMemory()) / (1024 * 1024)
    }

    @Test fun bigListIsMadeAndReadBackFast() {
        LiveTv.sourcesForTest = { LiveTv.Sources({ portal }, { emptyList() }, { addons }, free = { free }) }
        // Warm-up: the first run loads classes.
        LiveTv.build(portal, emptyList(), addons.take(10), free = free.take(10))

        val before = usedMb()
        var t = System.nanoTime()
        val list = LiveTv.load(app)
        val loadMs = (System.nanoTime() - t) / 1_000_000
        assertEquals(5000, list.size)
        assertTrue("liste ${loadMs} ms'de hazırlandı", loadMs < 8_000)
        val grown = usedMb() - before
        assertTrue("liste bellekte ${grown} MB tutuyor", grown < 60)

        // Read back from the device, as when the page opens after LeXia was closed.
        LiveTv.forgetForTest()
        t = System.nanoTime()
        val kept = LiveTv.cached(app)
        val readMs = (System.nanoTime() - t) / 1_000_000
        assertEquals(5000, kept.size)
        assertTrue("kayıtlı liste ${readMs} ms'de okundu", readMs < 5_000)

        // What the page does with it each time: sections, tabs, one category.
        t = System.nanoTime()
        repeat(5) {
            LiveTv.sections()
            LiveTv.sourceGroups()
            LiveTv.ofSection(kept, LiveTv.ADDONS).size
            LiveTv.channelsOf(app, "Kategori 7")
        }
        val pageMs = (System.nanoTime() - t) / 1_000_000 / 5
        assertTrue("sayfa işleri ${pageMs} ms sürdü", pageMs < 1_500)
    }

    @Test fun aPlaceThatHangsOrBreaksDoesNotHoldTheOthers() {
        LiveTv.sourceWaitMs = 1_500L
        LiveTv.sourcesForTest = {
            LiveTv.Sources(
                { portal },
                { Thread.sleep(60_000); emptyList() },
                { throw OutOfMemoryError("test") },
                free = { free }
            )
        }
        val t = System.nanoTime()
        val list = LiveTv.load(app)
        val ms = (System.nanoTime() - t) / 1_000_000
        assertEquals(5000, list.size)
        assertTrue("takılan kaynak ${ms} ms bekletti", ms < 10_000)
    }
}
