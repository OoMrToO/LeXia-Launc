package tv.lexia.launcher

import android.net.Uri
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.nuvio.tv.LeXiaPlaybackSecurity
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.util.Collections

/**
 * 22 Aralık: whose headers the player sends after a redirect, on every way it reads a film, against
 * real local servers. `localhost` is the provider's site and `127.0.0.1` another one. What the
 * provider's site gets is checked too: a source that needs its headers must go on playing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlayerRedirectTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val loopback: InetAddress = InetAddress.getByName("127.0.0.1")
    private val servers = mutableListOf<MockWebServer>()
    private val film = ByteArray(700_000) { (it * 31 + 7).toByte() }

    private val secrets = mapOf(
        "Authorization" to "Basic dXNlcjpwYXNz", "Cookie" to "sid=abc", "X-Debrid-Token" to "tok-3",
        "Password" to "gizli", "Username" to "ali-kullanici", "X-Custom-Thing" to "ours-only"
    )
    private val harmless = mapOf(
        "Referer" to "https://provider.example/", "Origin" to "https://provider.example", "User-Agent" to "LeXiaTest/1"
    )
    private val headers = secrets + harmless

    @After fun stop() { servers.forEach { runCatching { it.shutdown() } } }

    private class Site(val server: MockWebServer, val asked: MutableList<RecordedRequest>, val scheme: String) {
        fun at(host: String, path: String) = "$scheme://$host:${server.port}$path"
        fun on(path: String) = asked.toList().filter { it.path == path }
    }

    private fun site(https: Boolean = false, answer: (RecordedRequest) -> MockResponse): Site {
        val seen = Collections.synchronizedList(mutableListOf<RecordedRequest>())
        val s = MockWebServer()
        if (https) s.useHttps(selfSigned.sslSocketFactory(), false)
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse { seen += request; return answer(request) }
        }
        s.start(loopback, 0)
        servers += s
        return Site(s, seen, if (https) "https" else "http")
    }

    private val certificate by lazy { HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build() }
    private val selfSigned by lazy { HandshakeCertificates.Builder().heldCertificate(certificate).build() }

    private fun to(url: String) = MockResponse().setResponseCode(302).setHeader("Location", url)

    private fun bytes(r: RecordedRequest): MockResponse {
        val m = Regex("bytes=(\\d+)-(\\d*)").find(r.getHeader("Range").orEmpty())
        val from = m?.groupValues?.get(1)?.toInt() ?: 0
        if (from > film.lastIndex) return MockResponse().setResponseCode(416)
        val end = minOf(m?.groupValues?.get(2)?.toIntOrNull() ?: film.lastIndex, film.lastIndex)
        return MockResponse().setResponseCode(if (m == null) 200 else 206).setHeader("Content-Type", "video/mp4")
            .setHeader("Accept-Ranges", "bytes").setHeader("Content-Range", "bytes $from-$end/${film.size}")
            .setBody(Buffer().write(film, from, end - from + 1))
    }

    private fun RecordedRequest.nothingSecret() {
        secrets.forEach { (k, v) ->
            assertNull("$k went to $requestUrl", getHeader(k))
            assertFalse("$k's value went to $requestUrl", headers.toString().contains(v))
        }
    }

    private fun RecordedRequest.has(all: Map<String, String>) = all.forEach { (k, v) -> assertEquals("$k at $requestUrl", v, getHeader(k)) }

    /** The player's own client; the test's certificate counts as a real one. */
    private fun client(): OkHttpClient = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        .let { LeXiaPlaybackSecurity.httpClient(headers).newBuilder().sslSocketFactory(it.sslSocketFactory(), it.trustManager).build() }

    private fun ask(url: String, client: OkHttpClient = client()) = client.newCall(
        Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
    ).execute().use { it.code }

    // --- Every step of a redirect ------------------------------------------------------------------

    @Test fun anotherSiteGetsOnlyHarmlessHeaders() {
        val cdn = site { bytes(it) }
        val home = site { to(cdn.at("127.0.0.1", "/film")) }
        assertEquals(200, ask(home.at("localhost", "/play")))
        home.asked.single().has(headers)
        cdn.asked.single().also { it.nothingSecret(); it.has(harmless) }
    }

    /** Only on the client, as the player's reader gives them, not on the request itself. */
    @Test fun theClientsOwnHeadersFollowTheSameRule() {
        val cdn = site { bytes(it) }
        lateinit var home: Site
        val other = site { to(home.at("localhost", "/back")) }
        home = site { if (it.path == "/play") to(other.at("127.0.0.1", "/x")) else to(cdn.at("127.0.0.1", "/film")) }
        client().newCall(Request.Builder().url(home.at("localhost", "/play")).build()).execute().close()
        home.on("/play").single().has(headers)
        other.asked.single().also { it.nothingSecret(); it.has(harmless) }
        home.on("/back").single().nothingSecret()
        cdn.asked.single().nothingSecret()
    }

    @Test fun secretsDoNotComeBackAfterAnotherSite() {
        lateinit var home: Site
        val other = site { to(home.at("localhost", "/back")) }
        home = site { if (it.path == "/play") to(other.at("127.0.0.1", "/x")) else bytes(it) }
        assertEquals(200, ask(home.at("localhost", "/play")))
        home.on("/play").single().has(headers)
        home.on("/back").single().also { it.nothingSecret(); it.has(harmless) }
    }

    @Test fun httpToHttpsOnTheSameSiteKeepsEverything() {
        val secure = site(https = true) { bytes(it) }
        val plain = site { to(secure.at("localhost", "/film")) }
        assertEquals(200, ask(plain.at("localhost", "/play")))
        plain.asked.single().has(headers)
        secure.asked.single().has(headers)
    }

    @Test fun httpsToHttpSendsNoSecretInTheClear() {
        val plain = site { bytes(it) }
        val secure = site(https = true) { to(plain.at("localhost", "/film")) }
        assertEquals(200, ask(secure.at("localhost", "/play")))
        secure.asked.single().has(headers)
        plain.asked.single().also { it.nothingSecret(); it.has(harmless) }
    }

    /** http → https → http: once it was secure, it does not go back into the clear. */
    @Test fun aSecureStepIsNotUndone() {
        val last = site { bytes(it) }
        val secure = site(https = true) { to(last.at("localhost", "/film")) }
        val first = site { to(secure.at("localhost", "/s")) }
        assertEquals(200, ask(first.at("localhost", "/play")))
        secure.asked.single().has(headers)
        last.asked.single().nothingSecret()
    }

    @Test fun aRefererWithAPasswordAndAForcedHostStayHome() {
        val cdn = site { bytes(it) }
        val home = site { to(cdn.at("127.0.0.1", "/film")) }
        val given = mapOf("Referer" to "http://ali:gizli@localhost/", "Host" to "provider.example")
        LeXiaPlaybackSecurity.httpClient(given).newCall(
            Request.Builder().url(home.at("localhost", "/play")).apply { given.forEach { (k, v) -> header(k, v) } }.build()
        ).execute().close()
        home.asked.single().has(given)
        cdn.asked.single().also {
            assertNull(it.getHeader("Referer"))
            assertEquals("127.0.0.1:${cdn.server.port}", it.getHeader("Host"))
        }
    }

    // --- The film itself, as the player's own factory opens it ----------------------------------------

    private fun factory(url: String, parallel: Boolean, mime: String? = null): DataSource.Factory {
        val type = Class.forName("com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory")
        val made = type.getConstructor(android.content.Context::class.java).newInstance(context)
        type.getMethod("setUseParallelConnections", Boolean::class.java).invoke(made, parallel)
        type.getMethod("setParallelConnectionCount", Int::class.java).invoke(made, 2)
        type.getMethod("setParallelChunkSizeKb", Int::class.java).invoke(made, 128)
        val create = type.methods.first { it.name == "createMediaSource" }
        val given = arrayOfNulls<Any>(create.parameterCount)
        given[0] = context; given[1] = url; given[2] = headers
        given[3] = emptyList<Any>(); given[4] = emptyMap<String, Any>(); given[6] = emptyMap<String, String>(); given[7] = mime
        val source = create.invoke(made, *given)!!
        return find(source, DataSource.Factory::class.java, 0) ?: error("no reader in ${source.javaClass}")
    }

    /** The reader the media source holds, wherever its fields keep it. */
    private fun <T : Any> find(at: Any, type: Class<T>, deep: Int): T? {
        var c: Class<*>? = at.javaClass
        val fields = ArrayList<Any>()
        while (c != null && c != Any::class.java) {
            c.declaredFields.filter { !it.type.isPrimitive && !java.lang.reflect.Modifier.isStatic(it.modifiers) }.forEach { f ->
                runCatching { f.isAccessible = true; f.get(at) }.getOrNull()?.let { fields.add(it) }
            }
            c = c.superclass
        }
        fields.firstOrNull { type.isInstance(it) }?.let { return type.cast(it) }
        if (deep >= 3) return null
        return fields.filter { it.javaClass.name.startsWith("androidx.media3") || it.javaClass.name.startsWith("com.nuvio") }
            .firstNotNullOfOrNull { find(it, type, deep + 1) }
    }

    private fun read(from: DataSource.Factory, url: String, position: Long = 0): ByteArray {
        val source = from.createDataSource()
        val out = java.io.ByteArrayOutputStream()
        try {
            source.open(DataSpec.Builder().setUri(Uri.parse(url)).setPosition(position).build())
            val buf = ByteArray(32 * 1024)
            while (true) { val n = source.read(buf, 0, buf.size); if (n < 0) break; out.write(buf, 0, n) }
        } finally { source.close() }
        return out.toByteArray()
    }

    private fun playsAcrossSites(parallel: Boolean) {
        val cdn = site { bytes(it) }
        val home = site { to(cdn.at("127.0.0.1", "/film.mp4")) }
        val url = home.at("localhost", "/play.mp4")
        val reader = factory(url, parallel)
        assertArrayEquals("the film is not whole", film, read(reader, url))
        assertArrayEquals("a seek is not right", film.copyOfRange(500_000, film.size), read(reader, url, 500_000))
        home.asked.toList().forEach { it.has(headers) }
        assertTrue(cdn.asked.size > 1)
        cdn.asked.toList().forEach { it.nothingSecret(); it.has(harmless) }
    }

    /** Two connections at once (LeXia's default): the pieces are asked straight from the other site. */
    @Test fun theParallelReaderSendsNoSecretToTheOtherSite() = playsAcrossSites(parallel = true)

    @Test fun theSingleReaderSendsNoSecretToTheOtherSite() = playsAcrossSites(parallel = false)

    /** The pieces of a film that came back to the provider's site through another one. */
    @Test fun theParallelReaderRemembersTheWayBack() {
        lateinit var home: Site
        val other = site { to(home.at("localhost", "/back.mp4")) }
        home = site { if (it.path == "/play.mp4") to(other.at("127.0.0.1", "/x")) else bytes(it) }
        val url = home.at("localhost", "/play.mp4")
        val reader = factory(url, parallel = true)
        assertArrayEquals(film, read(reader, url))
        assertArrayEquals(film.copyOfRange(500_000, film.size), read(reader, url, 500_000))
        home.on("/play.mp4").forEach { it.has(headers) }
        assertTrue(home.on("/back.mp4").size > 1)
        home.on("/back.mp4").forEach { it.nothingSecret() }
    }

    /** A provider that serves the film itself and asks for its headers on every piece plays as before. */
    @Test fun aProviderThatChecksItsHeadersStillPlays() {
        for (parallel in listOf(true, false)) {
            val home = site { r ->
                when {
                    secrets.any { (k, v) -> r.getHeader(k) != v } -> MockResponse().setResponseCode(403)
                    r.path == "/play.mp4" -> to("/real/film.mp4")
                    else -> bytes(r)
                }
            }
            val url = home.at("localhost", "/play.mp4")
            val reader = factory(url, parallel)
            assertArrayEquals("parallel=$parallel", film, read(reader, url))
            assertArrayEquals(film.copyOfRange(300_000, film.size), read(reader, url, 300_000))
        }
    }

    /** HLS: the list went to another site, so its pieces are asked there directly. */
    @Test fun piecesOfARedirectedListGetNoSecret() {
        val cdn = site { MockResponse().setBody(if (it.path!!.endsWith("m3u8")) "#EXTM3U\n#EXTINF:4,\nseg1.ts\n" else "TSDATA") }
        val home = site { to(cdn.at("127.0.0.1", "/hls/index.m3u8")) }
        val url = home.at("localhost", "/index.m3u8")
        val reader = factory(url, parallel = false, mime = MimeTypes.APPLICATION_M3U8)
        assertTrue(String(read(reader, url)).startsWith("#EXTM3U"))
        assertEquals("TSDATA", String(read(reader, cdn.at("127.0.0.1", "/hls/seg1.ts"))))
        home.asked.single().has(headers)
        assertEquals(2, cdn.asked.size)
        cdn.asked.toList().forEach { it.nothingSecret(); it.has(harmless) }
    }

    /** HLS: another site the provider's own list names (no redirect) gets the headers, as before. */
    @Test fun piecesTheProvidersListNamesKeepTheirHeaders() {
        val cdn = site { MockResponse().setBody("TSDATA") }
        val home = site { MockResponse().setBody("#EXTM3U\n") }
        val url = home.at("localhost", "/index.m3u8")
        val reader = factory(url, parallel = false, mime = MimeTypes.APPLICATION_M3U8)
        read(reader, url)
        assertEquals("TSDATA", String(read(reader, cdn.at("127.0.0.1", "/seg1.ts"))))
        cdn.asked.single().has(headers)
    }

    /** A home server with a self-made certificate answers on the second, unchecked connection: the same rule there. */
    @Test fun theUncheckedHomeConnectionFollowsTheSameRule() {
        val cdn = site { bytes(it) }
        val home = site(https = true) { to(cdn.at("127.0.0.1", "/film")) }
        val player = LeXiaPlaybackSecurity.httpClient(headers)
        assertEquals(200, ask(home.at("localhost", "/play"), player))
        assertEquals(200, ask(cdn.at("127.0.0.1", "/piece"), player))
        home.asked.last().has(headers)
        assertEquals(2, cdn.asked.size)
        cdn.asked.toList().forEach { it.nothingSecret(); it.has(harmless) }
    }

    // --- The small readers beside the film --------------------------------------------------------------

    private fun internal(name: String): Any = Class.forName("com.nuvio.tv.ui.screens.player.$name").getField("INSTANCE").get(null)!!

    private fun httpClientOf(name: String): OkHttpClient = internal(name).let { o ->
        o.javaClass.getDeclaredField("httpClient").apply { isAccessible = true }.get(o) as OkHttpClient
    }

    @Test fun theSubtitleAndChapterReadersSendNoSecret() {
        for (name in listOf("autosync.EmbeddedSubtitleTimelineLoader", "MatroskaChapterLoader")) {
            lateinit var home: Site
            val other = site { to(home.at("localhost", "/back")) }
            home = site { if (it.path == "/play") to(other.at("127.0.0.1", "/x")) else bytes(it) }
            assertEquals(200, ask(home.at("localhost", "/play"), httpClientOf(name)))
            home.on("/play").single().has(headers)
            other.asked.single().also { it.nothingSecret(); it.has(harmless) }
            home.on("/back").single().nothingSecret()
        }
    }

    // --- Readers that follow redirects by themselves ------------------------------------------------------

    /** The other engine takes every header along, so it is given the end address, without the secrets. */
    @Test fun theOtherEngineGetsTheEndAddress() {
        val cdn = site { bytes(it) }
        val home = site { to(cdn.at("127.0.0.1", "/film")) }
        val url = home.at("localhost", "/play")
        assertEquals("not walked yet: no secrets", LeXiaPlaybackSecurity.Opened(url, harmless), LeXiaPlaybackSecurity.walked(url, headers))
        LeXiaPlaybackSecurity.walk(url, headers)
        assertEquals(LeXiaPlaybackSecurity.Opened(cdn.at("127.0.0.1", "/film"), harmless), LeXiaPlaybackSecurity.walked(url, headers))
        home.asked.single().has(headers)
        cdn.asked.single().nothingSecret()
    }

    @Test fun theOtherEngineOpensAFilmThatStaysHomeAsBefore() {
        val home = site { if (it.path == "/play") to("/film") else bytes(it) }
        val url = home.at("localhost", "/play")
        LeXiaPlaybackSecurity.walk(url, headers)
        assertEquals(LeXiaPlaybackSecurity.Opened(url, headers), LeXiaPlaybackSecurity.walked(url, headers))
    }

    /** Nothing to protect: nothing is asked ahead, nothing changes. */
    @Test fun aFilmWithoutSecretsIsNotWalked() {
        val home = site { bytes(it) }
        val url = home.at("localhost", "/play")
        assertEquals(LeXiaPlaybackSecurity.Opened(url, harmless), LeXiaPlaybackSecurity.walk(url, harmless))
        assertEquals(LeXiaPlaybackSecurity.Opened(url, harmless), LeXiaPlaybackSecurity.walked(url, harmless))
        assertTrue(home.asked.isEmpty())
    }

    @Test fun aWayThatCannotBeWalkedKeepsTheSecretsHere() {
        val home = site { bytes(it) }
        val url = home.at("localhost", "/play")
        home.server.shutdown()
        assertEquals(LeXiaPlaybackSecurity.Opened(url, harmless), LeXiaPlaybackSecurity.walk(url, headers))
    }

    /** The system's reader (frame rate), Android's own code: what it asks, and what it does with a redirect. */
    private fun systemReads(film: LeXiaPlaybackSecurity.Opened): Boolean {
        val type = Class.forName("android.media.MediaHTTPConnection")
        val reader = type.getConstructor().newInstance()
        type.getMethod("connect", String::class.java, String::class.java)
            .invoke(reader, film.url, film.headers.entries.joinToString("\r\n") { "${it.key}: ${it.value}" })
        return type.getMethod("getSize").invoke(reader) as Long > 0
    }

    @Test fun theSystemReaderSendsNoSecretToAnotherSite() {
        val cdn = site { bytes(it) }
        val home = site { to(cdn.at("127.0.0.1", "/film")) }
        assertTrue(systemReads(LeXiaPlaybackSecurity.forSystemReader(home.at("localhost", "/play"), headers)))
        assertTrue(cdn.asked.isNotEmpty())
        cdn.asked.toList().forEach { it.nothingSecret() }
    }

    /** The way changed after it was walked: the system's reader stops instead of taking the secrets along. */
    @Test fun theSystemReaderDoesNotLeaveByItself() {
        val cdn = site { bytes(it) }
        var leave = false
        val home = site { if (leave) to(cdn.at("127.0.0.1", "/film")) else bytes(it) }
        val film = LeXiaPlaybackSecurity.forSystemReader(home.at("localhost", "/play"), headers)
        assertTrue("a film that stays home opens", systemReads(film))
        home.asked.last().also { it.has(secrets); assertNull(it.getHeader("android-allow-cross-domain-redirect")) }
        leave = true
        assertFalse(systemReads(film))
        assertTrue(cdn.asked.isEmpty())
    }

    @Test fun theSystemReaderIsLeftAloneWithoutSecrets() =
        assertEquals(LeXiaPlaybackSecurity.Opened("http://localhost/x", harmless), LeXiaPlaybackSecurity.forSystemReader("http://localhost/x", harmless))

    // --- The older player ----------------------------------------------------------------------------------

    @Test fun theOlderPlayerFollowsTheSameRule() {
        lateinit var home: Site
        val other = site { to(home.at("localhost", "/back")) }
        home = site { if (it.path == "/play") to(other.at("127.0.0.1", "/x")) else bytes(it) }
        val url = home.at("localhost", "/play")
        assertArrayEquals(film, read(PlaybackHttp.factory(headers), url))
        home.on("/play").single().has(headers)
        other.asked.single().also { it.nothingSecret(); it.has(harmless) }
        home.on("/back").single().nothingSecret()
    }

    /** The speed measurement in the statistics panel reads like the film does. */
    @Test fun theSpeedTestSendsNoSecret() {
        val cdn = site { bytes(it) }
        val home = site { to(cdn.at("127.0.0.1", "/film.mp4")) }
        runBlocking {
            com.nuvio.tv.core.network.StreamSpeedTester.runParallelChunkTest(home.at("localhost", "/play.mp4"), headers, 128 * 1024L, 2)
        }
        home.asked.first().has(headers)
        assertTrue(cdn.asked.size > 1)
        cdn.asked.toList().forEach { it.nothingSecret() }
    }
}
