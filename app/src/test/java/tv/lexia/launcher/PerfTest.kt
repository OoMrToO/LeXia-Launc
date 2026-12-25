package tv.lexia.launcher

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The performance engine: device tiers, memory given back in steps, the quiet lane, caches. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PerfTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun film(title: String) = Pick(
        title = title, meta = "", overview = "", backdrop = "/$title.jpg", reason = "", trailer = "", logo = "",
        imdb = 7.0, year = "2020", genres = listOf("Dram"), runtime = 100, poster = "/$title-p.jpg"
    )

    @Test
    fun tiersFollowWhatAndroidSays() {
        assertEquals(0, Perf.classify(lowRam = true, totalMb = 4000, heapMb = 512, cores = 8))
        assertEquals(0, Perf.classify(lowRam = false, totalMb = 1024, heapMb = 256, cores = 4))
        assertEquals(0, Perf.classify(lowRam = false, totalMb = 2048, heapMb = 96, cores = 4))
        assertEquals(1, Perf.classify(lowRam = false, totalMb = 2048, heapMb = 256, cores = 4))
        assertEquals(2, Perf.classify(lowRam = false, totalMb = 4096, heapMb = 512, cores = 4))
        // Unknown total memory (0) is not taken for a weak TV.
        assertEquals(1, Perf.classify(lowRam = false, totalMb = 0, heapMb = 256, cores = 2))
    }

    @Test
    fun pictureCacheStaysAsBeforeOnOrdinaryTvsAndSmallerOnTightOnes() {
        assertEquals(48, Perf.pictureCacheMb(heap = 512, tight = false, room = false))
        assertEquals(32, Perf.pictureCacheMb(heap = 256, tight = false, room = false))
        assertEquals(24, Perf.pictureCacheMb(heap = 512, tight = true, room = false))
        assertEquals(16, Perf.pictureCacheMb(heap = 128, tight = true, room = false))
    }

    @Test
    fun aTvWithRoomKeepsHalfAsManyPostersMore() {
        assertEquals(72, Perf.pictureCacheMb(heap = 512, tight = false, room = true))
        assertEquals(47, Perf.pictureCacheMb(heap = 252, tight = false, room = true))
        assertEquals(24, Perf.pictureCacheMb(heap = 512, tight = true, room = true))
    }

    @Suppress("DEPRECATION")
    @Test
    fun memoryIsGivenBackInSteps() {
        assertEquals(1f, Perf.keepFor(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertEquals(0.5f, Perf.keepFor(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertEquals(0f, Perf.keepFor(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        // The screen just hidden (another app opened): pictures kept, coming back stays instant.
        assertEquals(1f, Perf.keepFor(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertEquals(0.5f, Perf.keepFor(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertEquals(0f, Perf.keepFor(ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        assertEquals(0f, Perf.keepFor(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test
    fun registeredCachesAreTrimmed() {
        val seen = ArrayList<Float>()
        val t = Perf.Trimmable { seen.add(it) }
        Perf.register(t)
        Perf.trim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE)
        Perf.trim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        Perf.trim(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(listOf(0.5f, 0f), seen)
    }

    @Test
    fun theSameQuietJobDoesNotRunTwiceAtOnce() {
        val gate = CountDownLatch(1)
        val ran = AtomicInteger()
        val done = CountDownLatch(1)
        assertTrue(Perf.later("test-same") { gate.await(5, TimeUnit.SECONDS); ran.incrementAndGet(); done.countDown() })
        assertFalse(Perf.later("test-same") { ran.incrementAndGet() })
        assertTrue(Perf.busy("test-same"))
        gate.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        val end = System.currentTimeMillis() + 2000
        while (Perf.busy("test-same") && System.currentTimeMillis() < end) Thread.sleep(10)
        assertFalse(Perf.busy("test-same"))
        assertEquals(1, ran.get())
        // Once done, it may run again; a failing job does not leave its name taken.
        val again = CountDownLatch(1)
        assertTrue(Perf.later("test-same") { again.countDown(); error("boom") })
        assertTrue(again.await(5, TimeUnit.SECONDS))
        val end2 = System.currentTimeMillis() + 2000
        while (Perf.busy("test-same") && System.currentTimeMillis() < end2) Thread.sleep(10)
        assertFalse(Perf.busy("test-same"))
    }

    /** A slow internet holds only the jobs that ask it: the bell and a page's marks go on. */
    @Test
    fun whatWaitsForTheInternetHoldsNothingElse() {
        val gate = CountDownLatch(1)
        val held = CountDownLatch(3)
        repeat(3) { i -> assertTrue(Perf.fetch("test-net-$i") { gate.await(20, TimeUnit.SECONDS); held.countDown() }) }
        val own = CountDownLatch(1)
        assertTrue(Perf.later("test-own") { own.countDown() })
        assertTrue(own.await(10, TimeUnit.SECONDS))
        assertTrue(Perf.busy("test-net-0"))
        // The same name is one job, whichever way it was asked.
        assertFalse(Perf.later("test-net-0") { })
        gate.countDown()
        assertTrue(held.await(10, TimeUnit.SECONDS))
    }

    /**
     * The quiet lane's queue has no bound (21 Aralık review): it holds at most one job per name,
     * and every name, even one made unique (Timings), is let go when its job ends. A burst far
     * above what the screens ask for drains and leaves nothing behind.
     */
    @Test
    fun aBurstOfDifferentJobsDrainsAndLeavesNoNameBehind() {
        val names = List(500) { "test-burst-$it" }
        val done = CountDownLatch(names.size)
        names.forEach { assertTrue(Perf.later(it) { done.countDown() }) }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        val end = System.currentTimeMillis() + 2000
        while (names.any { Perf.busy(it) } && System.currentTimeMillis() < end) Thread.sleep(10)
        assertTrue(names.none { Perf.busy(it) })
    }

    @Test
    fun pictureFolderDropsTheOldestFirst() {
        val dir = File(ctx.cacheDir, "trim-test").apply { deleteRecursively(); mkdirs() }
        val now = System.currentTimeMillis()
        for (i in 0 until 10) File(dir, "f$i").apply { writeBytes(ByteArray(100)); setLastModified(now - (10 - i) * 60_000L) }
        val left = Net.trimDir(dir, 450)
        assertEquals(400, left)
        assertEquals((6 until 10).map { "f$it" }.toSet(), dir.listFiles()!!.map { it.name }.toSet())
        // More is kept where the disk has plenty of room.
        assertEquals(80L shl 20, Net.diskLimit(500L shl 20))
        assertEquals(200L shl 20, Net.diskLimit(4L shl 30))
        // Already under: nothing goes.
        assertEquals(400, Net.trimDir(dir, 1000))
        assertEquals(4, dir.listFiles()!!.size)
    }

    @Test
    fun listsAreParsedOnceWhileTheirTextStaysTheSame() {
        val prefs = Prefs(ctx)
        prefs.watchlist = listOf(film("A"), film("B"))
        val first = prefs.watchlist
        assertSame(first, prefs.watchlist)
        // Another Prefs (another page) shares it.
        assertSame(first, Prefs(ctx).watchlist)
        assertEquals(listOf("A", "B"), first.map { it.title })
        // Written: read anew at once, never stale.
        prefs.watchlist = listOf(film("C")) + first
        val second = prefs.watchlist
        assertNotSame(first, second)
        assertEquals(listOf("C", "A", "B"), second.map { it.title })

        prefs.liked = mapOf("movie:1" to listOf("Dram"))
        assertSame(prefs.liked, prefs.liked)
        prefs.liked = prefs.liked + ("movie:2" to listOf("Komedi"))
        assertEquals(setOf("movie:1", "movie:2"), prefs.liked.keys)

        prefs.addRecent(film("R1"))
        prefs.addRecent(film("R2"))
        assertEquals(listOf("R2", "R1"), prefs.recent.map { it.title })
        prefs.reminders = listOf(film("S"))
        assertEquals(listOf("S"), prefs.reminders.map { it.title })
    }

    @Test
    fun tasteIsServedRightAfterALike() {
        // The test runs on the main thread: a like is learned by the next read, as before.
        assertTrue(Looper.myLooper() == Looper.getMainLooper())
        val prefs = Prefs(ctx)
        // Taste keeps the application it met first: here an earlier test's, whose empty records the
        // quiet lane could read and keep before this test did. The TV has one application.
        Taste::class.java.getDeclaredField("app").apply { isAccessible = true }.set(Taste, null)
        Taste.cached(ctx)
        prefs.liked = mapOf("movie:9" to listOf("Belgesel"), "movie:10" to listOf("Belgesel"), "movie:11" to listOf("Belgesel"))
        assertTrue("Belgesel" in Taste.cached(ctx).liked)
        prefs.liked = emptyMap()
        assertFalse("Belgesel" in Taste.cached(ctx).liked)
    }

    @Test fun tightTvTakesTheLighterBigPicture() {
        assertEquals("w1920_and_h1080_bestv2", Img.backdropSize(1920, tight = false))
        assertEquals("original", Img.backdropSize(3840, tight = false))
        assertEquals("w1280", Img.backdropSize(1920, tight = true))
        assertEquals("w1280", Img.backdropSize(1280, tight = false))
    }
}
