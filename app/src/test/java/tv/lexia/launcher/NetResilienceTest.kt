package tv.lexia.launcher

import android.app.Application
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

/**
 * The network under trouble: a busy server is asked once more, a missing file or no server at
 * all is not; an answer too big for a TV is refused.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NetResilienceTest {
    private lateinit var server: ServerSocket
    private lateinit var dir: File
    private val hits = AtomicInteger()
    /** The status of each answer in turn; 200 once it runs out. */
    private val statuses = ConcurrentLinkedQueue<Int>()
    @Volatile private var declaredLength: Long? = null
    private val body = "{\"ok\":true}".toByteArray()

    @Before
    fun start() {
        dir = Files.createTempDirectory("lexia-net2").toFile()
        Net.retryWaitMs = 10L
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        Thread {
            while (!server.isClosed) {
                val s = try { server.accept() } catch (e: Exception) { break }
                Thread {
                    s.use {
                        val r = it.getInputStream().bufferedReader()
                        while (!r.readLine().isNullOrEmpty()) { }
                        hits.incrementAndGet()
                        val code = statuses.poll() ?: 200
                        val out = it.getOutputStream()
                        if (code == 200) {
                            val len = declaredLength ?: body.size.toLong()
                            out.write("HTTP/1.1 200 OK\r\nContent-Length: $len\r\nConnection: close\r\n\r\n".toByteArray())
                            if (declaredLength == null) out.write(body)
                        } else {
                            val page = "busy".toByteArray()
                            out.write("HTTP/1.1 $code X\r\nContent-Length: ${page.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            out.write(page)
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
        Net.retryWaitMs = 800L
        Net.diskCache = null
        dir.deleteRecursively()
    }

    private fun url(name: String) = "http://127.0.0.1:${server.localPort}/$name"

    @Test
    fun aBusyServerIsAskedOnceMore() {
        statuses.add(503)
        assertArrayEquals(body, Net.bytes(url("list.json")))
        assertEquals(2, hits.get())
    }

    @Test
    fun rateLimitIsAskedOnceMoreOnly() {
        statuses.addAll(listOf(429, 429, 429))
        assertNull(Net.bytes(url("list.json")))
        // Not hammered: one try and one more.
        assertEquals(2, hits.get())
    }

    @Test
    fun aMissingFileIsNotAskedAgain() {
        statuses.add(404)
        assertNull(Net.bytes(url("missing.json")))
        assertEquals(1, hits.get())
    }

    @Test
    fun noServerAnswersAtOnceWithoutRetry() {
        val closed = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).let { val p = it.localPort; it.close(); p }
        val t = System.currentTimeMillis()
        assertNull(Net.bytes("http://127.0.0.1:$closed/x.json"))
        assertEquals(true, System.currentTimeMillis() - t < 5000)
    }

    @Test
    fun anAnswerTooBigForTheTvIsRefusedUnread() {
        declaredLength = Net.MAX_BYTES + 1
        assertNull(Net.bytes(url("film.mkv")))
    }

    /** What was sent is sent: the line to the server is let go of, not left open until memory is cleared. */
    @Test
    fun aPostLeavesNoConnectionOpen() {
        val rest = java.util.concurrent.LinkedBlockingQueue<Int>()
        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { own ->
            Thread {
                own.accept().use {
                    it.soTimeout = 3_000
                    val input = it.getInputStream()
                    while (true) { val line = StringBuilder(); while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) line.append(c.toChar()) }; if (line.isEmpty()) break }
                    repeat(5) { _ -> input.read() }
                    it.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".toByteArray()); flush() }
                    rest.put(try { input.read() } catch (e: java.net.SocketTimeoutException) { -2 })
                }
            }.start()
            org.junit.Assert.assertTrue(Net.postText("http://127.0.0.1:${own.localPort}/backup", "hello"))
            assertEquals("closed by LeXia (-2: still open)", -1, rest.poll(5, java.util.concurrent.TimeUnit.SECONDS))
        }
    }
}
