package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Güvenilirlik turu (16 Aralık): another app's video request, the headers a source sends, and an
 * update download that goes wrong in every way a TV meets.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReliabilityTest {
    private val servers = ArrayList<ServerSocket>()
    private lateinit var dir: File

    @Before fun setUp() {
        dir = Files.createTempDirectory("lexia-rel").toFile()
        Updater.lastTryWaitMs = 1L
    }

    @After fun tearDown() {
        servers.forEach { try { it.close() } catch (e: Exception) { } }
        dir.deleteRecursively()
    }

    /** One tiny HTTP server: [answer] gets the request line and headers, returns the raw reply. */
    private fun server(answer: (String, Map<String, String>) -> ByteArray): Int {
        val s = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        servers += s
        Thread {
            while (!s.isClosed) {
                val c = try { s.accept() } catch (e: Exception) { break }
                Thread {
                    c.use {
                        val r = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                        val line = r.readLine().orEmpty()
                        val headers = HashMap<String, String>()
                        while (true) {
                            val h = r.readLine()
                            if (h.isNullOrEmpty()) break
                            val i = h.indexOf(':')
                            if (i > 0) headers[h.substring(0, i).trim().lowercase()] = h.substring(i + 1).trim()
                        }
                        try {
                            it.getOutputStream().apply { write(answer(line, headers)); flush() }
                        } catch (e: Exception) {
                        }
                    }
                }.start()
            }
        }.start()
        return s.localPort
    }

    private fun reply(code: Int, body: ByteArray, length: Long = body.size.toLong(), extra: String = ""): ByteArray =
        "HTTP/1.1 $code X\r\nContent-Length: $length\r\nConnection: close\r\n$extra\r\n".toByteArray() + body

    private fun fakeApk(size: Int = (Updater.MIN_APK_BYTES + 10).toInt()) =
        ByteArray(size).also { it[0] = 'P'.code.toByte(); it[1] = 'K'.code.toByte(); it[2] = 3; it[3] = 4 }

    // ---------- Another app opens the player ----------

    @Test fun outsideAddressesThatArePlayed() {
        val data = dir.path
        assertTrue(PlayerActivity.acceptsExternal("https://cdn.example.com/film.m3u8", data))
        assertTrue(PlayerActivity.acceptsExternal("http://192.168.1.5:8080/film.mkv", data))
        assertTrue(PlayerActivity.acceptsExternal("content://com.android.providers.media/video/1", data))
        assertTrue(PlayerActivity.acceptsExternal("file:///storage/emulated/0/Movies/a.mp4", data))
    }

    @Test fun outsideAddressesThatAreRefused() {
        val data = dir.path
        for (bad in listOf(
            null, "", "   ", "javascript:alert(1)", "intent://x#Intent;end", "ftp://a/b.mp4", "rtsp://a/b",
            "https://", "http:///nohost.mp4", "content:///x", "not a link",
            "file://" + File(dir, "shared_prefs/lexia.xml").path,
            "file:///data/data/tv.lexia.launcher/shared_prefs/x.xml",
            "file:///data/user/0/tv.lexia.launcher/files/a",
            "file:///data/user_de/0/tv.lexia.launcher/files/a",
            "file:///proc/self/root/data/data/tv.lexia.launcher/a",
            "https://a.com/" + "x".repeat(70_000)
        )) assertFalse("must refuse: ${bad?.take(60)}", PlayerActivity.acceptsExternal(bad, data))
    }

    @Test fun linkIntoPrivateFolderIsFollowedFirst() {
        val outside = Files.createTempDirectory("lexia-out").toFile()
        try {
            File(dir, "secret.xml").writeText("x")
            val link = File(outside, "film.mp4")
            Files.createSymbolicLink(link.toPath(), File(dir, "secret.xml").toPath())
            assertTrue(PlayerActivity.privatePath(link.path, dir.path))
            assertFalse(PlayerActivity.privatePath(File(outside, "real.mp4").path, dir.path))
        } finally {
            outside.deleteRecursively()
        }
    }

    /** LeXia's own extras sent by another app are thrown away: no watch record is written. */
    @Test fun outsideAppCannotWriteWatchRecords() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = MediaPlaybackStore(app)
        val intent = Intent(Intent.ACTION_VIEW)
            .setClassName(app, PlayerActivity::class.java.name)
            .setDataAndType(Uri.parse("https://cdn.example.com/film.mp4"), "video/mp4")
            .putExtra("media.key", "tt0903747:1:1")
            .putExtra("media.watch.key", "tt0903747")
            .putExtra("media.mark.watched", true)
            .putExtra("media.next.title", "Sonraki")
            .putExtra("media.token", "guess")
        val controller = Robolectric.buildActivity(PlayerActivity::class.java, intent).setup()
        shadowOf(Looper.getMainLooper()).idle()
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("", store.last("tt0903747"))
        assertEquals(0L, store.resumePositionMs("tt0903747:1:1"))
        assertFalse("tt0903747" in Prefs(app).watched)
    }

    @Test fun outsideAppWithBadAddressClosesThePlayer() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val intent = Intent(Intent.ACTION_VIEW)
            .setClassName(app, PlayerActivity::class.java.name)
            .setDataAndType(Uri.parse("file://" + app.applicationInfo.dataDir + "/shared_prefs/lexia.xml"), "video/mp4")
        val activity = Robolectric.buildActivity(PlayerActivity::class.java, intent).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("player must close", activity.isFinishing)
    }

    // ---------- A source's headers ----------

    @Test fun headersOkHttpWouldRefuseAreDropped() {
        val clean = PlaybackHttp.sanitize(mapOf(
            "Referer" to "https://site.example/",
            "User-Agent" to " Mozilla/5.0 ",
            "X-Bad" to "a\r\nInjected: 1",
            "X-Turkish" to "çğü",
            "Bad Name" to "v",
            "X:Colon" to "v",
            "Range" to "bytes=0-",
            "Empty" to "  ",
            "X-Long" to "a".repeat(5000)
        ))
        assertEquals(mapOf("Referer" to "https://site.example/", "User-Agent" to "Mozilla/5.0"), clean)
        val many = (1..60).associate { "X-H$it" to "v" }
        assertEquals(24, PlaybackHttp.sanitize(many).size)
    }

    @Test fun signInHeadersStayWithTheirHost() {
        fun sends(name: String, from: okhttp3.HttpUrl, to: okhttp3.HttpUrl) =
            com.nuvio.tv.LeXiaPlaybackSecurity.isHarmless(name, "x") || com.nuvio.tv.LeXiaPlaybackSecurity.keepsCredentials(from, to)
        val src = "https://a.example/v.m3u8".toHttpUrl()
        assertTrue(sends("Authorization", src, "https://a.example/seg1.ts".toHttpUrl()))
        assertFalse(sends("Authorization", src, "https://cdn.other/seg1.ts".toHttpUrl()))
        assertFalse(sends("Authorization", src, "http://a.example/seg1.ts".toHttpUrl()))
        assertFalse(sends("Cookie", src, "http://cdn.other/seg1.ts".toHttpUrl()))
        // 22 Aralık: a cookie is a sign-in too, and stays home like the others.
        assertFalse(sends("Cookie", src, "https://cdn.other/seg1.ts".toHttpUrl()))
        assertTrue(sends("Cookie", src, "https://a.example/seg1.ts".toHttpUrl()))
        assertTrue(sends("Referer", src, "http://cdn.other/seg1.ts".toHttpUrl()))
        assertTrue(sends("Authorization", "http://a.example/v".toHttpUrl(), "http://a.example/w".toHttpUrl()))
    }

    /** A redirect to another host still gets Referer and User-Agent, but not the sign-in header. */
    @Test fun redirectToAnotherHostKeepsOnlyOrdinaryHeaders() {
        val seen = ConcurrentHashMap<String, String>()
        val video = "video".toByteArray()
        val target = server { _, h ->
            seen.putAll(h)
            reply(200, video)
        }
        val origin = server { _, _ -> reply(302, ByteArray(0), extra = "Location: http://localhost:$target/v.mp4\r\n") }
        val source = PlaybackHttp.factory(mapOf(
            "Referer" to "https://site.example/",
            "Authorization" to "Bearer secret",
            "Cookie" to "sid=1"
        )).createDataSource()
        source.open(DataSpec(Uri.parse("http://127.0.0.1:$origin/v.mp4")))
        source.close()
        assertEquals("https://site.example/", seen["referer"])
        assertNull("sign-in header went to another host", seen["authorization"])
        assertNull("the cookie went to another host", seen["cookie"])
        assertTrue(seen["user-agent"].orEmpty().isNotBlank())
    }

    // ---------- Update download ----------

    @Test fun apkCheck() {
        val f = File(dir, "a.apk")
        f.writeBytes(fakeApk())
        assertTrue(Updater.looksLikeApk(f))
        f.writeBytes("<html>Wi-Fi'ye giriş yap</html>".toByteArray() + ByteArray(Updater.MIN_APK_BYTES.toInt()))
        assertFalse(Updater.looksLikeApk(f))
        f.writeBytes(fakeApk(1000))
        assertFalse(Updater.looksLikeApk(f))
        f.writeBytes(ByteArray(0))
        assertFalse(Updater.looksLikeApk(f))
        assertFalse(Updater.looksLikeApk(File(dir, "missing.apk")))
    }

    @Test fun badHostsAreSkippedForTheNextOne() {
        val apk = fakeApk()
        val order = ConcurrentLinkedQueue<String>()
        val missing = server { _, _ -> order += "404"; reply(404, "yok".toByteArray()) }
        val broken = server { _, _ -> order += "503"; reply(503, "meşgul".toByteArray()) }
        val portal = server { _, _ -> order += "html"; reply(200, "<html>giriş</html>".toByteArray()) }
        val empty = server { _, _ -> order += "empty"; reply(200, ByteArray(0)) }
        val good = server { _, _ -> order += "ok"; reply(200, apk) }
        val target = File(dir, "update.apk")
        val got = Updater.downloadFrom(
            listOf(missing, broken, portal, empty, good).map { "http://127.0.0.1:$it/apk/app.apk" }, target
        ) { }
        assertEquals(listOf("404", "503", "html", "empty", "ok"), order.toList())
        assertEquals(apk.size.toLong(), got.length())
        assertTrue(Updater.looksLikeApk(got))
    }

    @Test fun cutDownloadIsNotKept() {
        val apk = fakeApk()
        // Says the whole size, sends half, then the line drops.
        val cut = server { _, _ -> reply(200, apk.copyOf(apk.size / 2), length = apk.size.toLong()) }
        val target = File(dir, "update.apk")
        try {
            Updater.downloadFrom(listOf("http://127.0.0.1:$cut/apk/app.apk"), target) { }
            fail("a cut download must not count")
        } catch (e: java.io.IOException) {
        }
        assertFalse("half file left behind", target.exists())
    }

    @Test fun noServerAtAll() {
        val closed = ServerSocket(0).let { val p = it.localPort; it.close(); p }
        val target = File(dir, "update.apk")
        try {
            Updater.downloadFrom(listOf("http://127.0.0.1:$closed/a.apk", "http://127.0.0.1:$closed/a.apk"), target) { }
            fail("no server must fail")
        } catch (e: java.io.IOException) {
        }
        assertFalse(target.exists())
    }

    @Test fun progressIsReported() {
        val apk = fakeApk()
        val good = server { _, _ -> reply(200, apk) }
        val seen = ArrayList<Int>()
        Updater.downloadFrom(listOf("http://127.0.0.1:$good/apk/app.apk"), File(dir, "u.apk")) { seen += it }
        assertTrue(seen.isNotEmpty())
        assertEquals(100, seen.last())
    }
}
