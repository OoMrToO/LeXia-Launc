package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** kullanıcı, 25 Aralık: "sesi kapalıyken altyazı gelsin, sese basınca gitsin"; an original trailer's stay. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TrailerPrompterTest {

    private val server = MockWebServer()
    private var file = ""
    private val seen = ArrayList<String>()
    private val prompter by lazy {
        TrailerPrompter { cues -> seen += cues.joinToString("|") { it.text.toString() } }
    }
    private val now get() = seen.lastOrNull().orEmpty()

    @Before fun open() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = if (file.isEmpty()) MockResponse().setResponseCode(500) else MockResponse().setBody(file)
        }
        server.start()
        TrailerWords.reset("http://127.0.0.1:1/", "http://127.0.0.1:1/", null)
        file = """{"events":[{"tStartMs":1000,"dDurationMs":2000,"segs":[{"utf8":"Kim o?"}]},{"tStartMs":3000,"dDurationMs":1000,"segs":[{"utf8":"Benim."}]},{"tStartMs":9000,"dDurationMs":1000,"segs":[{"utf8":"Son."}]}]}"""
    }

    @After fun close() = server.shutdown()

    private fun facts(title: String, heardTurkish: Boolean = false) = TrailerFacts(title, "", listOfNotNull(
        TrailerText("tr", false, server.url("/own").toString()), if (heardTurkish) TrailerText("tr", true, server.url("/heard").toString()) else null
    ))

    /** Until the lines are here (they come from another thread). */
    private fun came(id: String, facts: TrailerFacts, clock: (() -> Long)?): TrailerLines? {
        var done = false
        var out: TrailerLines? = null
        prompter.ask(id, facts, "TV", clock) { done = true; out = it }
        val until = System.currentTimeMillis() + 5_000
        while (!done && System.currentTimeMillis() < until) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() }
        assertTrue("came", done)
        return out
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Test fun eachLineComesAndGoesWithThePicture_andAfterAJump() {
        val zero = android.os.SystemClock.uptimeMillis()
        var jumped = 0L
        came("AAAAAAAAAAA", facts("F1 - Official Trailer")) { android.os.SystemClock.uptimeMillis() - zero + jumped }
        pass(900); assertEquals("", now)
        pass(200); assertEquals("Kim o?", now)
        pass(1_700); assertEquals("Kim o?", now)
        pass(300); assertEquals("Benim.", now)
        pass(1_100); assertEquals("", now)
        // The viewer skipped forward: at once, not at the next line.
        jumped = 9_100 - (android.os.SystemClock.uptimeMillis() - zero)
        pass(300); assertEquals("Son.", now)
        // And back.
        jumped = 1_500 - (android.os.SystemClock.uptimeMillis() - zero)
        pass(300); assertEquals("Kim o?", now)
        // Stopped: nothing more, and nothing left on the screen.
        prompter.stop()
        assertEquals("", now)
        val n = seen.size
        pass(20_000); assertEquals(n, seen.size)
    }

    /** Paused, the clock stands: it is looked at seldom, not all the time. */
    @Test fun whilePausedItRests() {
        var looks = 0
        came("AAAAAAAAAAA", facts("F1 - Official Trailer")) { looks++; 2_990 }
        pass(100)
        val first = looks
        pass(5_000)
        assertTrue("${looks - first}", looks - first in 5..12)
        assertEquals("Kim o?", now)
    }

    @Test fun aTurkishTrailersLinesAreForTheSilence_anOriginalsAlways() {
        came("AAAAAAAAAAA", facts("Şapkalı Kedi | Türkçe Dublajlı Fragman", heardTurkish = true)) { 1_500 }
        pass(300); assertEquals("Kim o?", now)
        prompter.heard = true
        assertEquals("", now)
        prompter.heard = false
        assertEquals("Kim o?", now)
        prompter.stop()
        prompter.heard = true
        came("BBBBBBBBBBB", facts("F1 - Official Trailer")) { 1_500 }
        pass(300); assertEquals("Kim o?", now)
        // Turned off by the viewer ("Altyazı: Kapalı").
        prompter.off = true
        assertEquals("", now)
        prompter.off = false
        assertEquals("Kim o?", now)
    }

    /** In YouTube's embedded player the player itself tells which line is due. */
    @Test fun inTheEmbeddedPlayerItIsTold() {
        came("AAAAAAAAAAA", facts("F1 - Official Trailer"), null)
        assertEquals("", now)
        prompter.due("AAAAAAAAAAA", 1)
        assertEquals("Benim.", now)
        // Another trailer's (the one before) has nothing to say.
        prompter.due("CCCCCCCCCCC", 0)
        assertEquals("Benim.", now)
        prompter.due("AAAAAAAAAAA", -1)
        assertEquals("", now)
        prompter.due("AAAAAAAAAAA", 99)
        assertEquals("", now)
    }

    /** 26 Aralık: a door shut for a moment cost the whole trailer its lines; they are asked for again while it plays. */
    @Test fun linesThatDidNotComeAreAskedForAgain() {
        val whole = file
        file = ""
        val told = ArrayList<TrailerLines?>()
        prompter.ask("AAAAAAAAAAA", facts("F1 - Official Trailer"), "TV", { 1_500 }) { told += it }
        fun until(ms: Long, done: () -> Boolean) {
            val end = System.currentTimeMillis() + ms
            while (!done() && System.currentTimeMillis() < end) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() }
        }
        until(5_000) { told.isNotEmpty() }
        assertEquals(listOf<TrailerLines?>(null), told)
        val asked = server.requestCount
        pass(3_000)
        Thread.sleep(100)
        assertEquals("not at once", asked, server.requestCount)
        pass(1_500)
        until(5_000) { server.requestCount > asked }
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("told once that there are none", 1, told.size)
        file = whole
        pass(12_500)
        until(5_000) { told.size > 1 }
        assertEquals(3, told.last()!!.lines.size)
        pass(300)
        assertEquals("Kim o?", now)
        // The trailer went before the next time: nobody asks for it any more.
        file = ""
        prompter.ask("BBBBBBBBBBB", facts("F2 - Official Trailer"), "TV", { 1_500 }) { told += it }
        until(5_000) { told.size > 2 }
        prompter.stop()
        val then = server.requestCount
        pass(60_000)
        Thread.sleep(100)
        assertEquals(then, server.requestCount)
    }

    /** The trailer changed while the lines of the last one were on their way: they are not its. */
    @Test fun linesOfTheLastTrailerAreNotTheNextOnes() {
        var late: TrailerLines? = null
        var said = 0
        prompter.ask("AAAAAAAAAAA", facts("F1 - Official Trailer"), "TV", { 1_500 }) { late = it; said++ }
        prompter.stop()
        val until = System.currentTimeMillis() + 700
        while (System.currentTimeMillis() < until) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle() }
        assertNull(late)
        assertEquals(0, said)
        assertEquals("", now)
    }

    @Test fun whatIsKnownOfTheTrailerIsKnownAtOnce() {
        prompter.ask("AAAAAAAAAAA", TrailerFacts("DECISION TO LEAVE | Official Trailer", "MUBI", listOf(TrailerText("ko", true, "http://127.0.0.1:1/"))), "TV", null) {}
        assertTrue(prompter.wordsInPicture)
        assertTrue(prompter.lift > 0.2f)
        prompter.ask("BBBBBBBBBBB", facts("F1 - Official Trailer"), "TV", null) {}
        assertTrue(!prompter.wordsInPicture)
        assertEquals(0f, prompter.lift)
        prompter.ask("CCCCCCCCCCC", TrailerFacts("Vahşi At Dokuz | Resmi Fragman", "", listOf(TrailerText("en", true, ""))), "TV", null) {}
        assertTrue(prompter.wordsInPicture)
    }
}
