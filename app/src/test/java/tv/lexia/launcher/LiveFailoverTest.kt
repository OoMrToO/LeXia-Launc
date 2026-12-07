package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaFailover
import com.nuvio.tv.LeXiaFailover.Signal
import com.nuvio.tv.LeXiaLive
import com.nuvio.tv.LeXiaLiveSources
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Collections

/**
 * Switching to another way of the same channel when the one playing stalls: when (a short dip is
 * nothing, a long stall or stalls that keep coming are), where to (another streaming network
 * first, a checked way only), and never back and forth or for ever.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiveFailoverTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val probed = Collections.synchronizedList(ArrayList<String>())

    private fun stream(url: String) = MediaStream("x", "x", "", url, emptyMap(), emptyList())

    // Addresses as Kool and TvVoo really give them (tokens shortened): one streaming network.
    private val koolAtv = "http://185.244.37.56:8008/sunshine/Um1O1uSAKGyYJD08"
    private val tvvooProxy = "https://tvvoo.stremio-italia.eu/live/manifest.m3u8?url=https%3A%2F%2Fvavoo.to%2Fvavoo-iptv%2Fplay%2F2325261286"
    private val tvvooSunshine = "https://dh1d0x4vhplnwwy.fu8oefd4v2dvlmaarur6crfp.com/sunshine/TgS5sLUt1S4lMegY"
    private val tvvooDirect = "https://vavoo.to/live2/play3/2325261286.m3u8"
    private val other = "https://cdn3.other-tv.net/hls/atv/index.m3u8"

    /** ATV from the subscription, Kool Türkiye, TvVoo Türkiye and another add-on. */
    private fun setUpAtv(link: String? = "http://portal/live/atv.ts") {
        LiveTv.sourcesForTest = {
            LiveTv.Sources(
                { LiveTv.PortalAnswer(emptyList(), listOf(Stalker.Channel("7", "TR: ATV HD", 3, "ffrt http://x/ch/7", "", ""))) },
                { emptyList() },
                {
                    listOf(
                        LeXiaLiveSources.Channel("r:plugin.kool", "Kool Türkiye", "kool:atv", "4K TR: ATV HD (1)", "", ""),
                        LeXiaLiveSources.Channel("r:plugin.tvvoo", "TvVoo Türkiye", "tvvoo:atv", "ATV RAW", "", "Movies"),
                        LeXiaLiveSources.Channel("r:other", "Başka", "o:atv", "ATV", "", "")
                    )
                }
            )
        }
        LiveTv.linkForTest = { link }
        LiveTv.streamsForTest = { s ->
            when (s.label) {
                "Kool Türkiye" -> listOf(stream(koolAtv))
                "TvVoo Türkiye" -> listOf(stream(tvvooProxy), stream(tvvooSunshine), stream(tvvooDirect))
                else -> listOf(stream(other))
            }
        }
        LiveTv.probeForTest = { url -> probed.add(url); LiveProbe.Verdict(true, "test") }
        LiveTv.load(app)
    }

    @Before fun setUp() {
        LiveTv.forgetForTest()
        LiveTv.OpenGate.done()
        Prefs(app).livePortal = "http://portal.test:8080/c/"
        Prefs(app).liveMac = "00:1A:79:00:00:01"
        Prefs(app).liveWorked = ""
        Prefs(app).liveHealth = ""
        File(app.filesDir, "live_tv.json").delete()
        File(app.filesDir, "live_portal.json").delete()
    }

    @After fun tearDown() {
        LiveTv.sourcesForTest = null
        LiveTv.linkForTest = null
        LiveTv.streamsForTest = null
        LiveTv.probeForTest = null
        LiveTv.forgetForTest()
    }

    // ── When ────────────────────────────────────────────────────────────────────

    @Test fun aShortDipIsLeftAlone() {
        val t = 1_000_000L
        assertEquals(Signal.FINE, LeXiaFailover.signal(t, 0L, emptyList(), emptyList(), true))
        assertEquals(Signal.FINE, LeXiaFailover.signal(t, 1_200L, listOf(t - 1_200L), emptyList(), true))
        // One earlier stall in the minute is still a passing dip.
        assertEquals(Signal.FINE, LeXiaFailover.signal(t, 0L, listOf(t - 40_000L), emptyList(), true))
    }

    @Test fun aLongerStallReadiesTheOtherWayAndALongOneSwitches() {
        val t = 1_000_000L
        assertEquals(Signal.WATCH, LeXiaFailover.signal(t, 1_600L, listOf(t - 1_600L), emptyList(), true))
        assertEquals(Signal.SWITCH, LeXiaFailover.signal(t, 4_000L, listOf(t - 4_000L), emptyList(), true))
    }

    @Test fun stallsThatKeepComingSwitchSooner() {
        val t = 1_000_000L
        // Two stalls in half a minute while playing: the other way is made ready.
        assertEquals(Signal.WATCH, LeXiaFailover.signal(t, 0L, listOf(t - 20_000L, t - 5_000L), emptyList(), true))
        // A third stall within the minute switches at 1.5 s, not 4 s.
        assertEquals(Signal.SWITCH, LeXiaFailover.signal(t, 1_600L, listOf(t - 50_000L, t - 20_000L, t - 1_600L), emptyList(), true))
        // Load errors that keep coming are a warning too.
        assertEquals(Signal.WATCH, LeXiaFailover.signal(t, 0L, emptyList(), listOf(t - 3_000L, t - 2_000L, t - 1_000L), true))
    }

    @Test fun withNoNetworkNothingIsSwitched() {
        val t = 1_000_000L
        assertEquals(Signal.FINE, LeXiaFailover.signal(t, 30_000L, listOf(t - 30_000L), emptyList(), netUp = false))
    }

    // ── Never back and forth, never for ever ────────────────────────────────────

    @Test fun switchesAreFewAndASourceLeftIsNotGoneBackTo() {
        val g = LeXiaFailover.Guard()
        var t = 0L
        assertTrue(g.allow(t))
        g.switched(t, "abonelik")
        assertFalse("not again within two minutes", g.allow(t + 60_000L))
        assertTrue("the source left is avoided", "abonelik" in g.avoided(t + 60_000L))
        assertFalse("for five minutes", "abonelik" in g.avoided(t + 5 * 60_000L + 1))
        t += 2 * 60_000L
        assertTrue(g.allow(t)); g.switched(t, "vavoo")
        t += 2 * 60_000L
        assertTrue(g.allow(t)); g.switched(t, "other-tv.net")
        t += 2 * 60_000L
        assertFalse("at most three in ten minutes", g.allow(t))
        assertFalse(g.allowChain(t))
        assertTrue("the window passes", g.allow(11 * 60_000L + 4 * 60_000L))
        g.reset()
        assertTrue("another channel starts afresh", g.allow(t))
        assertTrue(g.avoided(t).isEmpty())
    }

    @Test fun aFailedSwitchMayBeFollowedAtOnceButNotForEver() {
        val g = LeXiaFailover.Guard()
        g.switched(0L, "abonelik")
        // The way switched to failed: the next may follow at once (within the window's limit)…
        assertTrue(g.allowChain(1_000L)); g.switched(1_000L, "vavoo")
        assertTrue(g.allowChain(2_000L)); g.switched(2_000L, "other-tv.net")
        // …but a fourth is not: the usual mending (with its own limited rounds) takes over.
        assertFalse(g.allowChain(3_000L))
    }

    // ── Which ways are one ──────────────────────────────────────────────────────

    @Test fun koolAndTvVooAreOneStreamingNetwork() {
        val all = listOf(koolAtv, tvvooProxy, tvvooSunshine, tvvooDirect).map(LeXiaFailover::origin)
        assertEquals(listOf("vavoo", "vavoo", "vavoo", "vavoo"), all)
        assertEquals("vavoo", LeXiaFailover.origin("https://kool.to/play/1.m3u8"))
        assertEquals("vavoo", LeXiaFailover.origin("http://huhu.to/x"))
    }

    @Test fun otherAddressesGoByTheirSite() {
        assertEquals("other-tv.net", LeXiaFailover.origin(other))
        assertEquals(LeXiaFailover.origin("https://cdn1.example.com/a.m3u8"), LeXiaFailover.origin("https://edge7.example.com/b.m3u8"))
        assertEquals("trt.com.tr", LeXiaFailover.origin("https://tv-trt1.medya.trt.com.tr/master.m3u8"))
        assertEquals("10.0.0.5", LeXiaFailover.origin("http://10.0.0.5:8080/live/1.ts"))
        assertNotEquals(LeXiaFailover.origin("https://a.example.com/x"), LeXiaFailover.origin("https://a.example.org/x"))
    }

    @Test fun anotherNetworkComesBeforeAnotherAddressOfTheSameOne() {
        val ways = listOf(tvvooProxy, tvvooSunshine, other, tvvooDirect)
        val order = LeXiaFailover.standbyOrder(ways, LeXiaFailover::origin, "vavoo", emptySet())
        assertEquals(listOf(other, tvvooProxy, tvvooSunshine, tvvooDirect), order)
        // A network just left (avoided) comes after the others, still before the one playing.
        val o2 = LeXiaFailover.standbyOrder(listOf("http://10.0.0.5/a", other), LeXiaFailover::origin, "vavoo", setOf("10.0.0.5"))
        assertEquals(listOf(other, "http://10.0.0.5/a"), o2)
    }

    // ── Where to: the same channel from two (or more) places ─────────────────────

    @Test fun theSameChannelFromTheSubscriptionAndTheAddOnsIsOneCard() {
        setUpAtv()
        val ch = LiveTv.channels.single()
        assertEquals("p:7", ch.key)
        assertEquals(listOf("Abonelik", "Kool Türkiye", "TvVoo Türkiye", "Başka"), LiveTv.sourceNames(ch))
        assertEquals("Abonelik +3", LiveTv.sourceLabel(ch))
        assertTrue(LiveTv.inSection(ch, LiveTv.SUBSCRIPTION))
        assertTrue(LiveTv.inSection(ch, LiveTv.ADDONS))
    }

    @Test fun inEklentilerAChannelBothHaveIsInTheAddOnsCategoryNotTheSubscriptions() {
        LiveTv.sourcesForTest = {
            LiveTv.Sources(
                { LiveTv.PortalAnswer(listOf(Stalker.Genre("9", "TR ◆ ULUSAL")), listOf(Stalker.Channel("7", "TR: ATV HD", 3, "ffrt http://x/ch/7", "", "9"))) },
                { emptyList() },
                {
                    listOf(
                        LeXiaLiveSources.Channel("r:plugin.kool", "Kool Türkiye", "kool:atv", "4K TR: ATV HD (1)", "", ""),
                        LeXiaLiveSources.Channel("r:plugin.tvvoo", "TvVoo Türkiye", "tvvoo:atv", "ATV RAW", "", "Movies"),
                        LeXiaLiveSources.Channel("r:plugin.tvvoo", "TvVoo Türkiye", "tvvoo:cnn", "CNN TÜRK", "", "Haber")
                    )
                }
            )
        }
        LiveTv.load(app)
        val atv = LiveTv.channels.first { it.sources.any { s -> s.portal } }
        assertEquals("TR ◆ ULUSAL", LiveTv.groupIn(atv, LiveTv.SUBSCRIPTION))
        assertEquals("Film", LiveTv.groupIn(atv, LiveTv.ADDONS))
        assertEquals("Abonelik +2", LiveTv.sourceLabel(atv, LiveTv.SUBSCRIPTION))
        assertEquals("Kool Türkiye +2", LiveTv.sourceLabel(atv, LiveTv.ADDONS))
        val cnn = LiveTv.channels.first { it.sources.none { s -> s.portal } }
        assertEquals("Haber", LiveTv.groupIn(cnn, LiveTv.ADDONS))
        assertTrue(LiveTv.groups.containsAll(listOf("TR ◆ ULUSAL", "Film", "Haber")))
    }

    @Test fun theSectionItIsOpenedFromComesFirst() {
        setUpAtv()
        val key = LiveTv.channels.single().key
        LiveTv.prefer = LiveTv.SUBSCRIPTION
        assertEquals("Abonelik", LiveTv.candidate(app, key, 0)?.label)
        LiveTv.prefer = LiveTv.ADDONS
        assertEquals("Kool Türkiye", LiveTv.candidate(app, key, 0)?.label)
    }

    @Test fun aStallOnTheSubscriptionGoesToAnAddOnWithoutAskingTheSubscriptionAgain() {
        var links = 0
        setUpAtv()
        LiveTv.linkForTest = { links++; "http://portal/live/atv.ts" }
        val key = LiveTv.channels.single().key
        val playing = LiveTv.candidate(app, key, 0)!!
        assertEquals("abonelik", playing.origin)
        links = 0
        val next = LiveTv.standby(app, key, playing, emptySet())!!
        assertEquals("Kool Türkiye", next.label)
        assertEquals("vavoo", next.origin)
        assertEquals("one stream at a time: no second link while the subscription plays", 0, links)
        assertEquals(listOf(koolAtv), probed.toList())
    }

    @Test fun aStallOnKoolSkipsTvVooOfTheSameNetwork() {
        setUpAtv()
        val key = LiveTv.channels.single().key
        val playing = LeXiaLive.Candidate(koolAtv, emptyMap(), "Kool Türkiye")
        // The subscription is another network: it comes first (its link is not opened beforehand).
        val next = LiveTv.standby(app, key, playing, emptySet())!!
        assertEquals("Abonelik", next.label)
        assertTrue("the subscription's link is not fetched to check it", probed.isEmpty())
        // The subscription just failed: the other add-on's network, before TvVoo's (the same as Kool's).
        val after = LiveTv.standby(app, key, playing, setOf("abonelik"))!!
        assertEquals("Başka", after.label)
        assertEquals(other, after.url)
    }

    @Test fun aWayThatFailsItsCheckIsPassedOver() {
        setUpAtv(link = null)
        LiveTv.probeForTest = { url -> probed.add(url); LiveProbe.Verdict(url != other, if (url == other) "parça yok" else "ok") }
        val key = LiveTv.channels.single().key
        val playing = LeXiaLive.Candidate(koolAtv, emptyMap(), "Kool Türkiye")
        val next = LiveTv.standby(app, key, playing, emptySet())!!
        // The other network's way did not pass: TvVoo's (same network as Kool's, but another address) is next.
        assertEquals(tvvooProxy, next.url)
        assertEquals(listOf(other, tvvooProxy), probed.toList())
    }

    @Test fun noWorkingWayGivesNoSwitchAndAtMostThreeChecks() {
        setUpAtv(link = null)
        LiveTv.probeForTest = { url -> probed.add(url); LiveProbe.Verdict(false, "cevap yok") }
        val key = LiveTv.channels.single().key
        assertNull(LiveTv.standby(app, key, LeXiaLive.Candidate(koolAtv, emptyMap(), "Kool Türkiye"), emptySet()))
        assertEquals(3, probed.size)
    }

    @Test fun waysOfANetworkThatJustFailedAreTriedLast() {
        setUpAtv(link = null)
        LiveTv.prefer = LiveTv.ADDONS
        val key = LiveTv.channels.single().key
        val first = LiveTv.candidate(app, key, 0)!!
        assertEquals(koolAtv, first.url)
        // Kool stopped while playing: TvVoo's three addresses of the same network wait behind the other add-on.
        LiveTv.report(app, key, first, "stopped", 0L, netUp = true)
        val walk = ArrayList<String>()
        var attempt = 0
        while (walk.size < 10) {
            val c = LiveTv.candidate(app, key, attempt) ?: break
            walk.add(c.url)
            attempt = LeXiaLive.nextAttempt(attempt, c)
        }
        assertEquals(other, walk.first())
        assertEquals(5, walk.size)
        // It plays again: the order is as before.
        LiveTv.report(app, key, first, "opened", 900L, netUp = true)
        assertEquals(koolAtv, LiveTv.candidate(app, key, 0)?.url)
    }

    @Test fun aFaultWithNoNetworkBlamesNoSource() {
        setUpAtv(link = null)
        LiveTv.prefer = LiveTv.ADDONS
        val key = LiveTv.channels.single().key
        val first = LiveTv.candidate(app, key, 0)!!
        repeat(5) { LiveTv.report(app, key, first, "stopped", 0L, netUp = false) }
        assertFalse(LiveTv.health.resting(key, "Kool Türkiye"))
        assertEquals(koolAtv, LiveTv.candidate(app, key, 0)?.url)
    }

    @Test fun aQuickChannelChangeKeepsNothingOfTheLastOne() {
        setUpAtv()
        val key = LiveTv.channels.single().key
        // The other way of a channel left is never used for another: standby asks by channel.
        assertNull(LiveTv.standby(app, "p:nope", null, emptySet()))
        assertTrue(LiveTv.standby(app, key, null, emptySet()) != null)
    }
}
