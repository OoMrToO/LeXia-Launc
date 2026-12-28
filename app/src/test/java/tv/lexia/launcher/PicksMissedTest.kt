package tv.lexia.launcher

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 22 Aralık: a TV whose Wi-Fi came after LeXia opened kept yesterday's film list for three hours. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PicksMissedTest {
    private lateinit var home: MainActivity
    private lateinit var dead: String

    private fun field(name: String) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
    private fun missed(came: Int) =
        MainActivity::class.java.getDeclaredMethod("missedPicks", Int::class.java).apply { isAccessible = true }.invoke(home, came)

    /** Off the main thread, as the app does; whether a host answered. */
    private fun read(): Boolean {
        val m = MainActivity::class.java.getDeclaredMethod("readPicks", Int::class.java).apply { isAccessible = true }
        val lane = Executors.newSingleThreadExecutor()
        try { return lane.submit(Callable { m.invoke(home, 100) as Boolean }).get(30, TimeUnit.SECONDS) } finally { lane.shutdown() }
    }

    @Before
    fun start() {
        home = Robolectric.buildActivity(MainActivity::class.java).get()
        field("ui").set(home, Ui(home))
        field("prefs").set(home, Prefs(home))
        dead = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).let { val p = it.localPort; it.close(); "http://127.0.0.1:$p" }
        Net.onlyHosts = listOf(dead)
    }

    /** The film list being read by a thread the app started. */
    private fun readers() = Thread.getAllStackTraces().filterValues { t -> t.any { it.methodName.startsWith("startPicks") || it.methodName == "readPicks" } }.keys

    @After
    fun stop() {
        val left = readers()
        Net.onlyHosts = null
        assertTrue("left running for the next test: $left", left.isEmpty())
    }

    @Test
    fun readingSaysWhetherAHostAnswered() {
        assertFalse(read())
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { server ->
            Thread {
                while (!server.isClosed) {
                    val s = try { server.accept() } catch (e: Exception) { break }
                    s.use {
                        val r = it.getInputStream().bufferedReader()
                        while (!r.readLine().isNullOrEmpty()) { }
                        it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}".toByteArray())
                    }
                }
            }.apply { isDaemon = true }.start()
            Net.onlyHosts = listOf("http://127.0.0.1:${server.localPort}")
            assertTrue(read())
        }
    }

    @Test
    fun aMissedListIsAskedAgainInMinutesNotHours() {
        missed(0)
        assertTrue(field("picksMissed").getBoolean(home))
        assertFalse("still offline: not asked again at once", field("loadingPicks").getBoolean(home))
        val wait = field("lastPicks").getLong(home) + field("PICKS_EVERY_MS").getLong(null) - System.currentTimeMillis()
        assertEquals(10 * 60_000.0, wait.toDouble(), 30_000.0)
    }

    @Test
    fun aListMissedWhileTheInternetCameIsAskedAtOnce() {
        field("netCame").setInt(home, 1)
        val before = Thread.getAllStackTraces().keys
        missed(0)
        // The read it began ends here, on the dead host: later it would go on to the real ones and
        // hand their list to the next test's screen.
        (Thread.getAllStackTraces().keys - before).forEach { it.join(20_000) }
        assertTrue(field("loadingPicks").getBoolean(home))
        assertFalse(field("picksMissed").getBoolean(home))
    }
}
