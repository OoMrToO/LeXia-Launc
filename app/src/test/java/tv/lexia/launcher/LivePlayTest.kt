package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaLive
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
import java.util.Collections

/** Opening a channel: each way once, in the right order; the right one made ready; one player at a time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LivePlayTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val asked = Collections.synchronizedList(ArrayList<String>())

    private fun stream(url: String) = MediaStream("x", "x", "", url, emptyMap(), emptyList())

    /** "Kanal D" from the subscription and two providers; the second provider repeats one address. */
    private fun setUpChannel(link: String?) {
        LiveTv.sourcesForTest = {
            LiveTv.Sources(
                { LiveTv.PortalAnswer(emptyList(), listOf(Stalker.Channel("1", "TR: Kanal D HD", 1, "ffrt http://x/ch/1", "", ""))) },
                { emptyList() },
                {
                    listOf(
                        LeXiaLiveSources.Channel("a", "ProvA", "k1", "Kanal D", "", ""),
                        LeXiaLiveSources.Channel("b", "ProvB", "k2", "Kanal D", "", "")
                    )
                }
            )
        }
        LiveTv.linkForTest = { ref -> asked.add("link:$ref"); link }
        LiveTv.streamsForTest = { s ->
            asked.add("streams:${s.label}")
            when (s.label) {
                "ProvA" -> listOf(stream("http://a/1"), stream("http://a/2"))
                else -> listOf(stream("http://a/1"), stream("http://b/3"))
            }
        }
        LiveTv.load(app)
    }

    @Before fun setUp() {
        LiveTv.forgetForTest()
        LiveTv.OpenGate.done()
        Prefs(app).livePortal = "http://portal.test:8080/c/"
        Prefs(app).liveMac = "00:1A:79:00:00:01"
        Prefs(app).liveWorked = ""
        File(app.filesDir, "live_tv.json").delete()
        File(app.filesDir, "live_portal.json").delete()
    }

    @After fun tearDown() {
        LiveTv.sourcesForTest = null
        LiveTv.linkForTest = null
        LiveTv.streamsForTest = null
        LiveTv.OpenGate.done()
    }

    /** Every way the player would get, attempt after attempt, as the player moves on. */
    private fun walk(key: String): List<LeXiaLive.Candidate> {
        val got = ArrayList<LeXiaLive.Candidate>()
        var attempt = 0
        while (got.size < 10) {
            val c = LiveTv.candidate(app, key, attempt) ?: break
            got.add(c)
            attempt = LeXiaLive.nextAttempt(attempt, c)
        }
        return got
    }

    @Test fun eachWayIsTriedOnceWhenTheSubscriptionGivesNoLink() {
        setUpChannel(link = null)
        val ch = LiveTv.channels.single()
        assertEquals(3, ch.sources.size)
        val urls = walk(ch.key).map { it.url }
        assertEquals(listOf("http://a/1", "http://a/2", "http://b/3"), urls)
    }

    @Test fun theSubscriptionFirstThenTheOthers() {
        setUpChannel(link = "http://portal/live/1.ts")
        val ways = walk(LiveTv.channels.single().key)
        assertEquals(listOf("http://portal/live/1.ts", "http://a/1", "http://a/2", "http://b/3"), ways.map { it.url })
        assertEquals(listOf(0, 1, 2, 3), ways.map { it.at })
    }

    @Test fun theSourceThatLastOpenedComesFirstAndIsTheOneMadeReady() {
        Prefs(app).liveWorked = "{\"p:1\":\"ProvB\"}"
        setUpChannel(link = "http://portal/live/1.ts")
        val key = LiveTv.channels.single().key
        assertEquals("p:1", key)
        assertEquals("http://a/1", LiveTv.candidate(app, key, 0)?.url)
        assertEquals("ProvB", LiveTv.candidate(app, key, 0)?.label)
        asked.clear()
        LiveTv.prefetch(app, key)
        assertEquals(listOf("streams:ProvB"), asked.toList())
    }

    @Test fun afterTheLastWayThereIsNone() {
        setUpChannel(link = null)
        val key = LiveTv.channels.single().key
        assertEquals("http://b/3", LiveTv.candidate(app, key, 3)?.url)
        assertNull(LiveTv.candidate(app, key, 4))
    }

    @Test fun aSecondOkWhileOpeningIsLetGo() {
        assertTrue(LiveTv.OpenGate.tryStart(now = 1_000L))
        assertFalse("a second OK does not open a second player", LiveTv.OpenGate.tryStart(now = 2_000L))
        assertFalse(LiveTv.OpenGate.tryStart(now = 30_000L))
        LiveTv.OpenGate.done()
        assertTrue(LiveTv.OpenGate.tryStart(now = 31_000L))
        // A way that never answered does not keep the gate shut.
        assertTrue(LiveTv.OpenGate.tryStart(now = 31_000L + 45_000L))
    }

    @Test fun noWayBeforeAPictureIsTriedOnceMoreThenClosed() {
        assertEquals(LeXiaLive.NoWay.AGAIN_SOON, LeXiaLive.afterNoWay(everPlayed = false, rounds = 0, maxRounds = 5))
        assertEquals(LeXiaLive.NoWay.GIVE_UP, LeXiaLive.afterNoWay(everPlayed = false, rounds = 1, maxRounds = 5))
        assertEquals(LeXiaLive.NoWay.AGAIN_LATER, LeXiaLive.afterNoWay(everPlayed = true, rounds = 0, maxRounds = 5))
        assertEquals(LeXiaLive.NoWay.AGAIN_LATER, LeXiaLive.afterNoWay(everPlayed = true, rounds = 4, maxRounds = 5))
        assertEquals(LeXiaLive.NoWay.GIVE_UP, LeXiaLive.afterNoWay(everPlayed = true, rounds = 5, maxRounds = 5))
    }

    @Test fun passingFailuresAreNotRemembered() {
        assertTrue(LeXiaLive.lastingFailure(gotAddress = true, wasLate = false))
        assertFalse("a late answer", LeXiaLive.lastingFailure(gotAddress = true, wasLate = true))
        assertFalse("no address at all", LeXiaLive.lastingFailure(gotAddress = false, wasLate = false))
    }

    @Test fun theNextAttemptFollowsTheWayThatOpened() {
        // Asked for the first way, the third one came (the first two gave nothing): the next is the fourth.
        assertEquals(3, LeXiaLive.nextAttempt(0, LeXiaLive.Candidate("u", emptyMap(), "x", 2)))
        assertEquals(1, LeXiaLive.nextAttempt(0, LeXiaLive.Candidate("u", emptyMap(), "x", 0)))
        assertEquals(5, LeXiaLive.nextAttempt(4, LeXiaLive.Candidate("u", emptyMap(), "x")))
    }

    @Test fun aFailedGuideDownloadWaitsBeforeTheNext() {
        LiveGuide.forgetForTest()
        LiveGuide.sourceUrl = "http://127.0.0.1:9/epg.xml.gz"
        File(app.filesDir, "live_guide2.json").delete()
        LiveGuide.ensure(app)
        assertEquals(1, LiveGuide.downloads)
        // Every channel card asking again does not download again.
        repeat(5) { LiveGuide.ensure(app) }
        assertEquals(1, LiveGuide.downloads)
        assertEquals(2 * 60_000L, LiveGuide.waitAfter(1))
        assertEquals(4 * 60_000L, LiveGuide.waitAfter(2))
        assertEquals(60 * 60_000L, LiveGuide.waitAfter(9))
        LiveGuide.forgetForTest()
    }
}
