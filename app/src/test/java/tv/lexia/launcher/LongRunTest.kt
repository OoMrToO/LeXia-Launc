package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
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
import java.lang.ref.WeakReference
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 20 Aralık denetimi (uzun süreli çalışma): LeXia stays open for days on the TV. Background
 * readying is bounded, and a trailer page opened and closed again and again leaves nothing behind.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class LongRunTest {
    private fun film(n: Int) = Pick(
        title = "Film $n", meta = "", overview = "", backdrop = "", reason = "", trailer = "AAAAAAAAAA1", logo = "",
        imdb = 7.0, year = "2020", genres = emptyList(), runtime = 100, id = 1000 + n,
        trailers = emptyList(), imdbId = "tt${1_000_000 + n}"
    )

    @Before fun setUp() {
        StreailerTrailers.init(ApplicationProvider.getApplicationContext())
        StreailerTrailers.clearForTests()
    }

    @After fun tearDown() {
        StreailerTrailers.fetch = { null }
        StreailerTrailers.clearForTests()
    }

    private fun waitFor(ms: Long, ok: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (ok()) return true
            Thread.sleep(10)
        }
        return ok()
    }

    // The screensaver reads every film's trailer at each picture: one thread per film before.
    @Test fun aWholeFilmListIsAskedTwoAtATime() {
        val running = AtomicInteger()
        val most = AtomicInteger()
        val calls = AtomicInteger()
        val gate = CountDownLatch(1)
        StreailerTrailers.fetch = {
            calls.incrementAndGet()
            most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            try { gate.await(5, TimeUnit.SECONDS) } finally { running.decrementAndGet() }
            null
        }
        val threadsBefore = Thread.getAllStackTraces().keys.count { it.name == "lexia-streailer" }
        val films = (1..100).map { film(it) }
        // Ten slides of the screensaver, each reading the whole list again.
        repeat(10) { films.forEach { StreailerTrailers.prefetch(it) } }
        assertTrue(waitFor(2_000) { running.get() == 2 })
        assertTrue(StreailerTrailers.prefetchesForTests() <= 2 + StreailerTrailers.PREFETCH_QUEUE)
        val threads = Thread.getAllStackTraces().keys.count { it.name == "lexia-streailer" }
        assertTrue("threads: $threads", threads - threadsBefore <= 2)
        gate.countDown()
        assertTrue(waitFor(5_000) { StreailerTrailers.prefetchesForTests() == 0 })
        assertEquals(2, most.get())
        // Each film asked once at most (no duplicates however often it was read).
        assertTrue("calls: ${calls.get()}", calls.get() <= 2 + StreailerTrailers.PREFETCH_QUEUE)
        // An unanswered film is left alone for a while: read again, it is not asked again.
        val before = calls.get()
        repeat(5) { films.take(10).forEach { StreailerTrailers.prefetch(it) } }
        Thread.sleep(200)
        assertEquals(before, calls.get())
    }

    @Test fun theSameFilmIsAskedOnceAtATime() {
        val calls = AtomicInteger()
        val gate = CountDownLatch(1)
        StreailerTrailers.fetch = { calls.incrementAndGet(); gate.await(5, TimeUnit.SECONDS); null }
        val p = film(1)
        repeat(50) { StreailerTrailers.prefetch(p) }
        assertTrue(waitFor(2_000) { calls.get() == 1 })
        Thread.sleep(100)
        assertEquals(1, calls.get())
        gate.countDown()
        assertTrue(waitFor(5_000) { StreailerTrailers.prefetchesForTests() == 0 })
    }

    // The trailer page's readying: again once the address has gone stale, and a short list kept.
    @Test fun readyingIsTimedAndBounded() {
        val t0 = 5_000_000L
        assertTrue(TrailerActivity.claimWarm("lr-a", t0))
        assertFalse(TrailerActivity.claimWarm("lr-a", t0 + 60_000))
        assertTrue(TrailerActivity.claimWarm("lr-a", t0 + TrailerActivity.WARM_AGAIN_MS))
        (1..500).forEach { TrailerActivity.claimWarm("lr-$it", t0) }
        assertEquals(TrailerActivity.WARM_KEEP, TrailerActivity.warmedForTests())
    }

    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    private fun usedMb(): Long {
        repeat(3) { System.gc(); System.runFinalization(); Thread.sleep(50) }
        val r = Runtime.getRuntime()
        return (r.totalMemory() - r.freeMemory()) / (1024 * 1024)
    }

    /**
     * The trailer page opened, sent behind Home and back, and closed, 60 times: every closed page,
     * its web player and its pictures are let go, and memory does not keep rising.
     */
    @Test fun sixtyTrailerPagesLeaveNothingBehind() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Prefs(app).trailerNative = false
        val looper = shadowOf(Looper.getMainLooper())
        val pages = ArrayList<WeakReference<TrailerActivity>>()
        val webs = ArrayList<WeakReference<WebView>>()
        var destroyedWebs = 0
        var mbAt10 = 0L
        val cycles = 60
        for (i in 1..cycles) {
            val intent = Intent(app, TrailerActivity::class.java).putExtra("id", "AAAAAAAAAA1").putExtra("title", "Deneme $i")
            val controller = Robolectric.buildActivity(TrailerActivity::class.java, intent).setup()
            looper.idleFor(Duration.ofSeconds(2))
            val page = controller.get()
            val web = views(page.window.decorView).filterIsInstance<WebView>().firstOrNull()
            // Home and back while it plays.
            controller.pause().stop()
            looper.idleFor(Duration.ofSeconds(1))
            controller.restart().start().resume()
            looper.idleFor(Duration.ofSeconds(1))
            page.finish()
            controller.pause().stop().destroy()
            looper.idleFor(Duration.ofSeconds(1))
            if (web != null) {
                if (shadowOf(web).wasDestroyCalled()) destroyedWebs++
                webs.add(WeakReference(web))
            }
            pages.add(WeakReference(page))
            if (i == 10) mbAt10 = usedMb()
        }
        // A minute later, as on the TV: whatever was still waiting has run.
        looper.idleFor(Duration.ofSeconds(60))
        val mbAtEnd = usedMb()
        val alivePages = pages.count { it.get() != null }
        val aliveWebs = webs.count { it.get() != null }
        println("LongRunTest: $cycles trailer pages; alive pages $alivePages, alive web players $aliveWebs, " +
            "web players destroyed $destroyedWebs/${webs.size}; heap after 10: $mbAt10 MB, after $cycles: $mbAtEnd MB")
        assertEquals(webs.size, destroyedWebs)
        // The test framework may hold the very last page; none of the others stays.
        assertTrue("alive pages: $alivePages", alivePages <= 1)
        assertTrue("alive web players: $aliveWebs", aliveWebs <= 1)
        // 50 more pages must not have grown memory by more than a few MB (a page is several MB).
        assertTrue("heap $mbAt10 MB → $mbAtEnd MB", mbAtEnd - mbAt10 < 24)
    }
}
