package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * 29 Aralık: with no answer about the favourite people (no internet, a name TMDB does not know) "Senin için" asked
 * again the moment the last try failed, without end, and worked the whole row out on the main thread each time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class ForYouOfflineTest {
    private val c = Robolectric.buildActivity(MainActivity::class.java)
    private val home get() = c.get()
    private fun field(name: String) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }

    @After fun back() {
        try { c.pause().stop().destroy() } catch (_: Throwable) { }
        Net.onlyHosts = null
    }

    @Test fun peopleNotAnsweredForAreNotAskedForAgainAtOnce() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        c.create()
        // Two films watched to the end, by the same person: a favourite to ask about.
        val history = WatchHistory(home)
        for (i in 1..2) Pick("Film $i", "", "", "/b$i.jpg", "", "", "", 7.0, "2024", listOf("Dram"), 100, "/p$i.jpg", director = "Test Yönetmeni", id = i)
            .let { history.finished(it, "tmdb:$i") }
        MainActivity::class.java.getDeclaredMethod("refreshForYou").apply { isAccessible = true }.invoke(home)
        assertTrue("there is a favourite to ask about", field("forYouFetching").getBoolean(home))

        // The answer (none) comes back to the main thread within moments; nothing may be on its way after that.
        val until = System.currentTimeMillis() + 5_000
        var tries = 0
        while (field("forYouFetching").getBoolean(home) && System.currentTimeMillis() < until) {
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            tries++
        }
        assertTrue("still asking after $tries looks", !field("forYouFetching").getBoolean(home))
        // It is asked for again some minutes later, not tomorrow.
        val wait = field("forYouWorksAt").getLong(home) + 20 * 3600_000L - System.currentTimeMillis()
        assertEquals(10 * 60_000.0, wait.toDouble(), 60_000.0)
    }
}
