package tv.lexia.launcher

import android.net.Uri
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.nuvio.tv.LeXiaSourceProbe
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.util.Collections

/**
 * 22 Aralık: the source page's question ([LeXiaSourceProbe]) and the player's own reader ask the same
 * local server; a source the player opens is not taken for a dead one, and nothing more is sent for it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ProbeAndPlayerTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val servers = mutableListOf<MockWebServer>()
    private val cert by lazy { HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build() }
    private val net: Any = Class.forName("com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking").getField("INSTANCE").get(null)!!
    private lateinit var real: OkHttpClient

    /** The player's shared client, kept in its lazy field: for these tests it trusts the test's certificate. */
    private var shared: OkHttpClient
        get() = net.javaClass.methods.first { it.name.startsWith("getPlaybackHttpClient") }.invoke(net) as OkHttpClient
        set(value) {
            val lazy = net.javaClass.getDeclaredField("playbackHttpClient\$delegate").apply { isAccessible = true }.get(null)!!
            lazy.javaClass.getDeclaredField("_value").apply { isAccessible = true }.set(lazy, value)
        }

    @Before fun start() {
        real = shared
        val trusted = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val base = real.newBuilder().sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager).build()
        shared = net.javaClass.getDeclaredMethod("withHttp2Fallback", OkHttpClient::class.java, Set::class.java)
            .apply { isAccessible = true }.invoke(net, base, setOf(426)) as OkHttpClient
        forget()
    }

    @After fun stop() {
        shared = real
        forget()
        servers.forEach { runCatching { it.shutdown() } }
    }

    /** Nothing an earlier question left behind (cookies, servers known to want HTTP/2). */
    private fun forget() {
        val jar = com.nuvio.tv.NuvioApplication.extensionCookieJar
        (jar.javaClass.getDeclaredField("store").apply { isAccessible = true }.get(jar) as MutableMap<*, *>).clear()
        net.javaClass.methods.first { it.name.startsWith("clearHttp2HostsForTest") }.invoke(net)
    }

    private class Site(val server: MockWebServer, val asked: MutableList<RecordedRequest>, val scheme: String) {
        fun home(path: String) = "$scheme://localhost:${server.port}$path"
        fun other(path: String) = "$scheme://127.0.0.1:${server.port}$path"
    }

    private fun site(https: Boolean = false, answer: (RecordedRequest) -> MockResponse): Site {
        val seen = Collections.synchronizedList(mutableListOf<RecordedRequest>())
        val s = MockWebServer()
        if (https) s.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse { seen += request; return answer(request) }
        }
        s.start(InetAddress.getByName("127.0.0.1"), 0)
        servers += s
        return Site(s, seen, if (https) "https" else "http")
    }

    private fun to(url: String) = MockResponse().setResponseCode(302).setHeader("Location", url)
    private fun ok(type: String = "video/mp4", body: String = "\u0000\u0000\u0000\u0018ftypmp42") = MockResponse().setHeader("Content-Type", type).setBody(body)
    private fun code(n: Int) = MockResponse().setResponseCode(n)

    /** HTTP/2 carries no Connection header; the test server writes "HTTP/1.1" for both. */
    private fun RecordedRequest.http1() = getHeader("Connection") != null

    private fun factory(url: String, headers: Map<String, String>, parallel: Boolean, mime: String?): DataSource.Factory {
        val type = Class.forName("com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory")
        val made = type.getConstructor(android.content.Context::class.java).newInstance(context)
        type.getMethod("setUseParallelConnections", Boolean::class.java).invoke(made, parallel)
        type.getMethod("setParallelConnectionCount", Int::class.java).invoke(made, 2)
        type.getMethod("setParallelChunkSizeKb", Int::class.java).invoke(made, 128)
        val create = type.methods.first { it.name == "createMediaSource" }
        val a = arrayOfNulls<Any>(create.parameterCount)
        a[0] = context; a[1] = url; a[2] = headers; a[3] = emptyList<Any>(); a[4] = emptyMap<String, Any>(); a[6] = emptyMap<String, String>(); a[7] = mime
        return find(create.invoke(made, *a)!!, 0) ?: error("no reader")
    }
    private fun find(at: Any, deep: Int): DataSource.Factory? {
        var c: Class<*>? = at.javaClass; val fields = ArrayList<Any>()
        while (c != null && c != Any::class.java) {
            c.declaredFields.filter { !it.type.isPrimitive && !java.lang.reflect.Modifier.isStatic(it.modifiers) }
                .forEach { f -> runCatching { f.isAccessible = true; f.get(at) }.getOrNull()?.let { fields.add(it) } }
            c = c.superclass
        }
        fields.firstOrNull { it is DataSource.Factory }?.let { return it as DataSource.Factory }
        return if (deep >= 3) null else fields.filter { it.javaClass.name.startsWith("androidx.media3") || it.javaClass.name.startsWith("com.nuvio") }.firstNotNullOfOrNull { find(it, deep + 1) }
    }

    private fun probe(url: String, headers: Map<String, String> = emptyMap()): Boolean { forget(); return LeXiaSourceProbe(url, headers, 2_500, 2_500).answers() }

    /** As LeXia plays: a film over two connections, a list ([hls]) over one. */
    private fun plays(url: String, headers: Map<String, String> = emptyMap(), hls: Boolean = false): Boolean {
        forget()
        val source = factory(url, headers, parallel = true, mime = if (hls) MimeTypes.APPLICATION_M3U8 else null).createDataSource()
        return try {
            source.open(DataSpec.Builder().setUri(Uri.parse(url)).build())
            source.read(ByteArray(8), 0, 8) > 0
        } catch (_: java.io.IOException) { false } finally { runCatching { source.close() } }
    }

    private fun same(expected: Boolean, url: String, headers: Map<String, String> = emptyMap(), hls: Boolean = false) {
        assertEquals("player", expected, plays(url, headers, hls))
        assertEquals("probe", expected, probe(url, headers))
    }

    private val referer = mapOf("Referer" to "https://provider.example/")

    // --- A cookie the way sets -----------------------------------------------------------------------

    private fun gate(name: String) = site { r ->
        if (r.path == "/play.$name") to("/film.$name").addHeader("Set-Cookie", "gate=1; Path=/")
        else if (r.getHeader("Cookie") == "gate=1") ok() else code(403)
    }

    @Test fun aCookieSetOnTheWayGoesBackToThatServer() = same(true, gate("mp4").home("/play.mp4"))

    /** The player keeps no cookies for a list. */
    @Test fun notForAList() = same(false, gate("m3u8").home("/play.m3u8"), hls = true)

    @Test fun thatCookieGoesToNoOtherServer() {
        val cdn = site { ok() }
        val home = site { to(cdn.other("/film.mp4")).addHeader("Set-Cookie", "gate=1; Path=/") }
        same(true, home.home("/play.mp4"))
        cdn.asked.toList().forEach { assertNull(it.getHeader("Cookie")) }
    }

    /** https → http on the same server name: what was given over https is not sent in the clear. */
    @Test fun thatCookieIsNotSentInTheClear() {
        for (kind in listOf("gate=1", "gate=1; Secure")) {
            val plain = site { ok() }
            val secure = site(https = true) { to(plain.home("/film.mp4")).addHeader("Set-Cookie", kind) }
            assertTrue(probe(secure.home("/play.mp4")))
            assertNull(plain.asked.single().getHeader("Cookie"))
        }
    }

    /** Asking changes nothing for the player: a source that was not chosen leaves no cookie. */
    @Test fun askingLeavesNoCookieBehind() {
        val s = gate("mp4")
        assertTrue(probe(s.home("/play.mp4")))
        val jar = com.nuvio.tv.NuvioApplication.extensionCookieJar
        assertTrue((jar.javaClass.getDeclaredField("store").apply { isAccessible = true }.get(jar) as Map<*, *>).isEmpty())
    }

    // --- HTTP/2 --------------------------------------------------------------------------------------

    private fun modern(refusal: Int) = site(https = true) { if (it.http1()) code(refusal) else ok() }

    @Test fun aServerThatWantsHttp2IsAskedThatWay() {
        same(true, modern(426).home("/film.mp4"))
        same(true, modern(426).home("/film.mp4"), referer)
        same(true, modern(403).home("/list.m3u8"), referer, hls = true)
    }

    /** Only where the player tries it too. */
    @Test fun http2IsNotTriedElsewhere() {
        same(false, modern(403).home("/list.m3u8"), hls = true)
        same(false, modern(403).home("/film.mp4"), referer)
    }

    @Test fun aRefusalThatStaysIsAskedOnceMoreOnly() {
        val s = site(https = true) { code(426) }
        assertFalse(probe(s.home("/film.mp4")))
        assertEquals(2, s.asked.size)
    }

    /** The second question carries no more than the first. */
    @Test fun theHttp2QuestionKeepsTheSecretsHome() {
        val secret = mapOf("Cookie" to "sid=gizli", "X-Key" to "gizli")
        val cdn = modern(426)
        val home = site(https = true) { to(cdn.other("/film.mp4")) }
        assertTrue(probe(home.home("/play.mp4"), secret))
        assertEquals(2, cdn.asked.size)
        cdn.asked.toList().forEach { r -> secret.keys.forEach { assertNull(it, r.getHeader(it)) } }
        home.asked.toList().forEach { r -> secret.forEach { (k, v) -> assertEquals(v, r.getHeader(k)) } }
    }

    // --- A film called a web page --------------------------------------------------------------------

    @Test fun aFilmOrListCalledAWebPageIsStillOne() {
        same(true, site { ok("text/html; charset=UTF-8") }.home("/film.mp4"))
        same(true, site { ok("text/html", "#EXTM3U\n") }.home("/list.m3u8"), hls = true)
    }

    @Test fun aRealPageIsNoVideo() {
        for (body in listOf("<!doctype html>", "\n  <html>", "Not found", "{\"error\":1}", ""))
            assertFalse(body, probe(site { ok("text/html", body) }.home("/film.mp4")))
    }
}
