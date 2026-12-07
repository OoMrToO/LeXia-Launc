package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaLiveSources
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Canlı TV's channel list when the subscription is slow, fails, answers late or is read twice at once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiveLoadTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val listFile get() = File(app.filesDir, "live_tv.json")

    private fun portal(vararg names: String) = LiveTv.PortalAnswer(
        listOf(Stalker.Genre("1", "Ulusal")),
        names.mapIndexed { i, n -> Stalker.Channel("${i + 1}", n, i + 1, "ffrt http://x/ch/${i + 1}", "", "1") }
    )

    private val provider = listOf(LeXiaLiveSources.Channel("p1", "Canlı", "e1", "Eklenti Kanalı", "", "Eklenti"))

    private fun use(portal: (() -> LiveTv.PortalAnswer)?) {
        LiveTv.sourcesForTest = { LiveTv.Sources(portal, { emptyList() }, { provider }) }
    }

    private fun portalChannels() = LiveTv.channels.count { ch -> ch.sources.any { it.portal } }

    @Before fun setUp() {
        LiveTv.forgetForTest()
        Prefs(app).livePortal = "http://portal.test:8080/c/"
        Prefs(app).liveMac = "00:1A:79:00:00:01"
        listFile.delete()
        File(app.filesDir, "live_portal.json").delete()
        LiveTv.portalWaitMs = 60_000L
    }

    @After fun tearDown() {
        LiveTv.sourcesForTest = null
        LiveTv.onChanged = null
        LiveTv.portalWaitMs = 60_000L
    }

    @Test fun aWholeReadIsKeptAndSaved() {
        use { portal("TRT 1", "Kanal D") }
        LiveTv.load(app)
        assertEquals(3, LiveTv.channels.size)
        assertEquals(2, portalChannels())
        assertTrue(LiveTv.fresh())
        assertTrue(listFile.exists())
    }

    @Test fun aSlowSubscriptionKeepsItsChannelsAndTheLateAnswerComesIn() {
        use { portal("TRT 1", "Kanal D") }
        LiveTv.load(app)
        val saved = listFile.readText()

        // Next time it answers after the wait, with one channel more.
        val late = CountDownLatch(1)
        LiveTv.onChanged = { late.countDown() }
        LiveTv.portalWaitMs = 200L
        use { Thread.sleep(1_200L); portal("TRT 1", "Kanal D", "Show TV") }
        LiveTv.load(app)
        assertEquals("the last answer stands in", 2, portalChannels())
        assertEquals(3, LiveTv.channels.size)
        assertEquals("a list made while waiting is not saved", saved, listFile.readText())
        assertFalse("read again next time", LiveTv.fresh())
        assertEquals("", LiveTv.problem)

        assertTrue("the late answer arrives", late.await(5, TimeUnit.SECONDS))
        assertEquals(3, portalChannels())
        assertTrue(LiveTv.fresh())
        assertTrue(listFile.readText().contains("Show TV"))
    }

    @Test fun aFailingSubscriptionKeepsItsLastChannels() {
        use { portal("TRT 1", "Kanal D") }
        LiveTv.load(app)
        use { throw java.io.IOException("Portal 503 döndürdü") }
        LiveTv.load(app)
        assertEquals(2, portalChannels())
        assertEquals("", LiveTv.problem)
        assertFalse(LiveTv.fresh())
        // An empty answer is not taken as "no channels" either.
        use { LiveTv.PortalAnswer(emptyList(), emptyList()) }
        LiveTv.load(app)
        assertEquals(2, portalChannels())
    }

    @Test fun afterAnUpdateWithNoKeptAnswerTheListOnScreenStays() {
        // The list from before this version: on disk, no subscription answer kept beside it.
        val old = JSONObject().put("g", JSONArray().put("Ulusal")).put("c", JSONArray().put(
            LiveTv.Channel("p:1", "TRT 1", 1, "", "Ulusal", listOf(LiveTv.Source(true, "ffrt http://x/ch/1", "1", "", "", "Abonelik"))).toJson()
        ))
        listFile.writeText(old.toString())
        LiveTv.cached(app)
        assertEquals(1, portalChannels())
        LiveTv.portalWaitMs = 150L
        val late = CountDownLatch(1)
        LiveTv.onChanged = { late.countDown() }
        use { Thread.sleep(1_000L); portal("TRT 1") }
        LiveTv.load(app)
        assertEquals("no add-on-only list in place of the subscription's", 1, portalChannels())
        assertEquals(old.toString(), listFile.readText())
        assertTrue(late.await(5, TimeUnit.SECONDS))
    }

    @Test fun nothingYetAndSlowSaysSo() {
        LiveTv.portalWaitMs = 150L
        LiveTv.sourcesForTest = { LiveTv.Sources({ Thread.sleep(1_000L); portal("TRT 1") }, { emptyList() }, { emptyList() }) }
        val late = CountDownLatch(1)
        LiveTv.onChanged = { late.countDown() }
        LiveTv.load(app)
        assertTrue(LiveTv.channels.isEmpty())
        assertTrue(LiveTv.problem.contains("geç cevap"))
        assertFalse(listFile.exists())
        // Then the channels come by themselves.
        assertTrue(late.await(5, TimeUnit.SECONDS))
        assertEquals(1, LiveTv.channels.size)
        assertEquals("", LiveTv.problem)
    }

    @Test fun twoReadsAtOnceAskTheSubscriptionOnce() {
        val asked = AtomicInteger()
        use { asked.incrementAndGet(); Thread.sleep(400L); portal("TRT 1", "Kanal D") }
        val threads = (1..3).map { Thread { LiveTv.load(app) }.also { it.start() } }
        threads.forEach { it.join(10_000L) }
        assertEquals(1, asked.get())
        assertEquals(2, portalChannels())
    }

    @Test fun aReadForASubscriptionNoLongerSetUpChangesNothing() {
        use { Thread.sleep(500L); portal("TRT 1") }
        val reading = Thread { LiveTv.load(app) }.also { it.start() }
        Thread.sleep(100L)
        Prefs(app).liveMac = "00:1A:79:00:00:02"
        reading.join(10_000L)
        assertTrue(LiveTv.channels.isEmpty())
        assertFalse(listFile.exists())
    }
}
