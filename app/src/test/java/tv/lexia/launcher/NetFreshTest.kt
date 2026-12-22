package tv.lexia.launcher

import android.app.Application
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue

/** 22 Aralık hız ve ağ taraması: an unchanged film list is not downloaded again at every start. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NetFreshTest {
    private lateinit var server: ServerSocket
    private lateinit var dir: File
    private val body = """{"picks":[{"id":1}]}"""
    @Volatile private var tag = "W/\"one\""
    /** The If-None-Match of each request ("" without one). */
    private val asked = ConcurrentLinkedQueue<String>()

    private val host get() = "http://127.0.0.1:${server.localPort}"

    @Before
    fun start() {
        dir = Files.createTempDirectory("lexia-fresh").toFile()
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        Thread {
            while (!server.isClosed) {
                val s = try { server.accept() } catch (e: Exception) { break }
                s.use {
                    val r = it.getInputStream().bufferedReader()
                    var match = ""
                    while (true) {
                        val line = r.readLine()
                        if (line.isNullOrEmpty()) break
                        if (line.startsWith("If-None-Match:", ignoreCase = true)) match = line.substringAfter(':').trim()
                    }
                    asked.add(match)
                    val out = it.getOutputStream()
                    if (match == tag) out.write("HTTP/1.1 304 Not Modified\r\nETag: $tag\r\nConnection: close\r\n\r\n".toByteArray())
                    else out.write("HTTP/1.1 200 OK\r\nETag: $tag\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                    out.flush()
                }
            }
        }.apply { isDaemon = true }.start()
    }

    @After
    fun stop() {
        server.close()
        Net.diskCache = null
        dir.deleteRecursively()
    }

    private fun keptList(): File {
        val f = File(dir, "pick.json")
        val first = Net.fresh("/pick.json?t=1", f, whole = false, from = listOf(host))!!
        assertEquals(body, first.body)
        f.writeText(first.body!!)
        Net.keepTag(f, first)
        return f
    }

    @Test
    fun anUnchangedListIsNotDownloadedAgain() {
        val f = keptList()
        val again = Net.fresh("/pick.json?t=2", f, whole = true, from = listOf(host))!!
        assertTrue(again.same)
        assertNull(again.body)
        assertEquals(listOf("", tag), asked.toList())
    }

    @Test
    fun aNewListComesWhole() {
        val f = keptList()
        tag = "W/\"two\""
        val again = Net.fresh("/pick.json?t=2", f, whole = true, from = listOf(host))!!
        assertFalse(again.same)
        assertEquals(body, again.body)
    }

    @Test
    fun aBrokenMissingOrChangedCopyIsDownloadedWhole() {
        val f = keptList()
        // Could not be read as a list.
        assertEquals(body, Net.fresh("/pick.json", f, whole = false, from = listOf(host))!!.body)
        // Not the file the tag was kept for.
        f.appendText(" ")
        assertEquals(body, Net.fresh("/pick.json", f, whole = true, from = listOf(host))!!.body)
        f.delete()
        assertEquals(body, Net.fresh("/pick.json", f, whole = true, from = listOf(host))!!.body)
        assertEquals(listOf("", "", "", ""), asked.toList())
    }

    @Test
    fun anotherHostsTagIsNotUsedAndADeadHostIsPassed() {
        val f = keptList()
        val closed = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).let { val p = it.localPort; it.close(); p }
        assertTrue(Net.fresh("/pick.json", f, whole = true, from = listOf("http://127.0.0.1:$closed", host))!!.same)
        assertEquals(body, Net.fresh("/pick.json", f, whole = true, from = listOf("http://localhost:${server.localPort}"))!!.body)
        assertNull(Net.fresh("/pick.json", f, whole = true, from = listOf("http://127.0.0.1:$closed")))
    }

    @Test
    fun aKeptPictureThatCannotBeReadIsDownloaded() {
        Net.diskCache = dir
        val address = "$host/poster.jpg"
        // Something unreadable under the picture's name (a folder reads as an error, like a bad disk block).
        File(dir, address.hashCode().toUInt().toString(16) + "_" + address.length).mkdirs()
        val read = Net::class.java.getDeclaredMethod("cachedBytes", String::class.java).apply { isAccessible = true }
        assertArrayEquals(body.toByteArray(), read.invoke(Net, address) as ByteArray?)
    }
}
