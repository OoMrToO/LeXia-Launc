package tv.lexia.launcher

import android.app.Application
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.net.InetAddress
import java.time.Duration
import java.util.Collections
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * TMDB's pictures and lists come side by side over one connection that stays open (a page of posters came in half the
 * time, 24 Aralık), with the rules of every other download: who we are, a busy server once more, nothing endless.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NetTogetherTest {
    private val server = MockWebServer()
    private val asked: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())
    private val statuses = ConcurrentLinkedQueue<Int>()
    @Volatile private var before: () -> Unit = {}
    private val picture = ByteArray(30_000) { (it * 7).toByte() }
    private fun url(name: String) = server.url("/t/p/w342/$name").toString()

    @Before fun start() {
        val own = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").addSubjectAlternativeName("localhost").build()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(own).build().sslSocketFactory(), false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request
                before()
                return when (val s = statuses.poll() ?: 200) {
                    200 -> MockResponse().setBody(Buffer().write(picture))
                    else -> MockResponse().setResponseCode(s).setBody("busy")
                }
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(own.certificate).build()
        Net.together = Net.Together(listOf(server.url("/").toString())) { sslSocketFactory(trust.sslSocketFactory(), trust.trustManager) }
        Net.retryWaitMs = 10L
    }

    @After fun stop() {
        Net.together = Net.Together()
        Net.retryWaitMs = 800L
        server.shutdown()
    }

    @Test fun aPagesPostersComeSideBySideOverOneConnection() {
        assertArrayEquals(picture, Net.bytes(url("first.jpg")))
        // Each of the six is answered only when all six have been asked.
        val all = CountDownLatch(6)
        before = { all.countDown(); assertTrue(all.await(5, TimeUnit.SECONDS)) }
        val came = Collections.synchronizedList(mutableListOf<ByteArray?>())
        val threads = (1..6).map { Thread { came += Net.bytes(url("$it.jpg")) }.apply { start() } }
        threads.forEach { it.join(10_000) }
        assertEquals(6, came.size)
        came.forEach { assertArrayEquals(picture, it) }
        // One after another on the same connection, the first one's.
        assertEquals((0..6).toList(), asked.map { it.sequenceNumber }.sorted())
        assertEquals(setOf("LeXia"), asked.map { it.getHeader("User-Agent") }.toSet())
    }

    @Test fun aBusyServerIsAskedOnceMoreAMissingFileIsNot() {
        statuses.add(429)
        assertArrayEquals(picture, Net.bytes(url("a.jpg")))
        assertEquals(2, asked.size)
        statuses.addAll(listOf(503, 503, 503))
        assertNull(Net.bytes(url("b.jpg")))
        assertEquals(4, asked.size)
        statuses.clear()
        statuses.add(404)
        assertNull(Net.bytes(url("c.jpg")))
        assertEquals(5, asked.size)
        // The connection is as good as before.
        assertArrayEquals(picture, Net.bytes(url("d.jpg")))
        assertEquals((0..5).toList(), asked.map { it.sequenceNumber })
    }

    @Test fun somethingEndlessIsRefusedUnread() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setHeader("Content-Length", Net.MAX_BYTES + 1)
        }
        val t = System.nanoTime()
        assertNull(Net.bytes(url("film.mkv")))
        assertTrue((System.nanoTime() - t) / 1_000_000 < 4_000)
    }

    /** The TV slept: the connection may be dead without a word, and every picture asked on it would wait for its time limit. */
    @Test fun afterALongRestTheConnectionIsNewAgain() {
        Net.bytes(url("a.jpg"))
        ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
        Net.bytes(url("b.jpg"))
        ShadowSystemClock.advanceBy(Duration.ofMinutes(9))
        Net.bytes(url("c.jpg"))
        assertEquals(listOf(0, 1, 0), asked.map { it.sequenceNumber })
    }

    @Test fun noServerAnswersAtOnce() {
        server.shutdown()
        val t = System.nanoTime()
        assertNull(Net.bytes(url("a.jpg")))
        assertTrue((System.nanoTime() - t) / 1_000_000 < 5_000)
    }

    /** A silent server is not waited for by every poster of a page; it is asked again soon, or at once when the internet is back. */
    @Test fun aSilentServerIsLeftAloneForAMoment() {
        var tries = 0
        val dead = object : okhttp3.Dns {
            override fun lookup(hostname: String): List<java.net.InetAddress> { tries++; throw java.net.UnknownHostException(hostname) }
        }
        val was = Net.together
        Net.together = Net.Together(listOf("https://image.tmdb.org/")) { dns(dead) }
        fun ask() = assertNull(Net.bytes("https://image.tmdb.org/t/p/w342/a.jpg"))
        repeat(20) { ask() }
        assertEquals(Net.Together.SILENT_AFTER, tries)
        ShadowSystemClock.advanceBy(Duration.ofMillis(Net.Together.SILENT_MS + 1))
        ask()
        assertEquals(Net.Together.SILENT_AFTER + 1, tries)
        ask()
        assertEquals(Net.Together.SILENT_AFTER + 1, tries)
        Net.together.wake()
        ask()
        assertEquals(Net.Together.SILENT_AFTER + 2, tries)
        Net.together = was
    }

    /** A page left in the middle: its thread is stopped, and stays stopped. */
    @Test fun aStoppedThreadGetsNothing() {
        before = { Thread.sleep(3_000) }
        var got: ByteArray? = picture
        var still = false
        val t = Thread { got = Net.bytes(url("a.jpg")); still = Thread.currentThread().isInterrupted }
        t.start()
        for (i in 1..1000) { if (asked.isNotEmpty()) break; Thread.sleep(5) }
        assertEquals(1, asked.size)
        t.interrupt()
        t.join(2_000)
        assertNull(got)
        assertTrue(still)
    }

    @Test fun onlyTmdbsAddresses() {
        val real = Net.Together()
        assertTrue(real.takes("https://image.tmdb.org/t/p/w342/a.jpg"))
        assertTrue(real.takes("https://api.themoviedb.org/3/movie/1"))
        assertEquals(false, real.takes("https://lexia-tv.pages.dev/data/pick.json"))
        assertEquals(false, real.takes("https://image.tmdb.org.example.com/a.jpg"))
    }
}
