package tv.lexia.launcher

import android.app.Application
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Pictures from the network: one download for the same picture asked at once; none decoded once unwanted. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NetPictureTest {
    private lateinit var server: ServerSocket
    private lateinit var dir: File
    private val hits = AtomicInteger()
    private val release = CountDownLatch(1)
    private val body = ByteArray(4096) { it.toByte() }
    @Volatile private var status = 200

    /** A tiny HTTP server: counts each request, answers once [release] opens. */
    @Before
    fun start() {
        dir = Files.createTempDirectory("lexia-net").toFile()
        Net.diskCache = dir
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        Thread {
            while (!server.isClosed) {
                val s = try { server.accept() } catch (e: Exception) { break }
                Thread {
                    s.use {
                        val r = it.getInputStream().bufferedReader()
                        while (!r.readLine().isNullOrEmpty()) { }
                        hits.incrementAndGet()
                        release.await(5, TimeUnit.SECONDS)
                        val out = it.getOutputStream()
                        if (status == 200) {
                            out.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            out.write(body)
                        } else {
                            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        }
                        out.flush()
                    }
                }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    @After
    fun stop() {
        server.close()
        Net.diskCache = null
        dir.deleteRecursively()
    }

    private fun url(name: String) = "http://127.0.0.1:${server.localPort}/$name"

    @Test
    fun samePictureAskedAtOnceIsDownloadedOnce() {
        val u = url("hero.jpg")
        val ok = AtomicInteger()
        val threads = List(3) { Thread { if (Net.keep(u)) ok.incrementAndGet() } }
        threads.forEach { it.start() }
        // All three are waiting on the one download before it answers.
        val deadline = System.currentTimeMillis() + 5000
        while (hits.get() < 1 && System.currentTimeMillis() < deadline) Thread.sleep(10)
        Thread.sleep(200)
        release.countDown()
        threads.forEach { it.join(5000) }
        assertEquals(1, hits.get())
        assertEquals(3, ok.get())
        assertTrue(Net.onDisk(u))
        // No half-written file is left behind.
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".part") })
    }

    @Test
    fun pictureNoLongerWantedIsKeptButNotDecoded() {
        release.countDown()
        val u = url("old.jpg")
        assertNull(Net.bitmap(u, 1920, true) { false })
        // Downloaded all the same: on disk for the next time it is asked.
        assertTrue(Net.onDisk(u))
        assertEquals(1, hits.get())
    }

    @Test
    fun aFailedDownloadDoesNotBlockTheNextTry() {
        release.countDown()
        status = 404
        val u = url("missing.jpg")
        assertNull(Net.bitmap(u, 500, true))
        assertNull(Net.bitmap(u, 500, true))
        // Asked again, not answered from a stuck entry.
        assertEquals(2, hits.get())
    }
}
