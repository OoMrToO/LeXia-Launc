package tv.lexia.launcher

import android.net.Uri
import com.nuvio.tv.LeXiaPlaybackSecurity
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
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
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * The player's connection rules ([LeXiaPlaybackSecurity]) against real local servers: an unchecked
 * certificate only on the home network, login headers only on their own site (redirects, HLS
 * playlists and pieces, https → http), and the rest of the headers kept so providers still work.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackSecurityTest {
    private val servers = mutableListOf<MockWebServer>()
    private val loopback: InetAddress = InetAddress.getByName("127.0.0.1")

    private val providerHeaders = mapOf(
        "Authorization" to "Bearer secret-1",
        "Cookie" to "sid=abc",
        "X-Api-Key" to "key-2",
        "X-Debrid-Token" to "tok-3",
        "Referer" to "https://provider.example/",
        "Origin" to "https://provider.example",
        "User-Agent" to "LeXiaTest/1"
    )

    @After fun stop() { servers.forEach { runCatching { it.shutdown() } } }

    private fun server(https: HandshakeCertificates? = null): MockWebServer =
        MockWebServer().also { s ->
            https?.let { s.useHttps(it.sslSocketFactory(), false) }
            s.start(loopback, 0)
            servers += s
        }

    /** A self-made certificate, as a NAS or Jellyfin at home makes for itself (trusted by no one). */
    private fun selfSigned(): HandshakeCertificates {
        val held = HeldCertificate.Builder().commonName("nas").addSubjectAlternativeName("nas.local").build()
        return HandshakeCertificates.Builder().heldCertificate(held).build()
    }

    private fun redirectTo(url: String) = MockResponse().setResponseCode(302).setHeader("Location", url)

    private fun RecordedRequest.sensitiveGone() {
        assertNull("Authorization went to another site", getHeader("Authorization"))
        assertNull("Cookie went to another site", getHeader("Cookie"))
        assertNull("X-Api-Key went to another site", getHeader("X-Api-Key"))
        assertNull("a token went to another site", getHeader("X-Debrid-Token"))
    }

    private fun RecordedRequest.harmlessKept() {
        assertEquals("LeXiaTest/1", getHeader("User-Agent"))
        assertEquals("https://provider.example/", getHeader("Referer"))
        assertEquals("https://provider.example", getHeader("Origin"))
    }

    // --- Which servers are "home" -------------------------------------------------------------

    @Test fun homeServersAreKnownByTheirAddress() {
        listOf(
            "localhost", "127.0.0.1", "10.0.0.5", "172.16.1.1", "172.31.255.255", "192.168.1.20",
            "169.254.3.4", "100.100.1.1", "::1", "[::1]", "fe80::1%wlan0", "fd12:3456::1", "nas",
            "jellyfin.local", "plex.lan", "router.home.arpa", "box.internal", "::ffff:192.168.1.2"
        ).forEach { assertTrue("$it is at home", LeXiaPlaybackSecurity.isLocalHost(it)) }
        listOf(
            "example.com", "cdn.example.com.tr", "8.8.8.8", "172.32.0.1", "192.169.0.1", "100.128.0.1",
            "2001:4860::8888", "local.example.com", "evil-localhost.com", "", "999.1.1.1", "1.2.3"
        ).forEach { assertFalse("$it is on the internet", LeXiaPlaybackSecurity.isLocalHost(it)) }
    }

    @Test fun uncheckedCertificatesOnlyForHomeHttps() {
        assertTrue(LeXiaPlaybackSecurity.insecureTlsAllowed("https://192.168.1.5:8920/v.mkv".toHttpUrl()))
        assertFalse(LeXiaPlaybackSecurity.insecureTlsAllowed("https://cdn.example.com/v.mkv".toHttpUrl()))
        assertFalse(LeXiaPlaybackSecurity.insecureTlsAllowed("http://192.168.1.5/v.mkv".toHttpUrl()))
    }

    // --- Certificates --------------------------------------------------------------------------

    /** 1a. The player's own client opens a home server with a self-made certificate. */
    @Test fun homeServerWithSelfMadeCertificateOpens() {
        val s = server(selfSigned())
        s.enqueue(MockResponse().setBody("video"))
        val url = "https://127.0.0.1:${s.port}/film.mkv"
        LeXiaPlaybackSecurity.httpClient().newCall(Request.Builder().url(url).build()).execute().use {
            assertEquals(200, it.code)
            assertEquals("video", it.body!!.string())
        }
    }

    /** 1b. The same self-made certificate on an internet name: refused, nothing is sent. */
    @Test fun internetServerWithBadCertificateIsRefused() {
        val s = server(selfSigned())
        s.enqueue(MockResponse().setBody("video"))
        val toLocal = object : Dns { override fun lookup(hostname: String) = listOf(loopback) }
        val permissive = trustAll(toLocal)
        val client = OkHttpClient.Builder().dns(toLocal).proxy(java.net.Proxy.NO_PROXY)
            .addInterceptor(LeXiaPlaybackSecurity.tlsFallback { permissive })
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
            .build()
        try {
            client.newCall(Request.Builder().url("https://media.example.com:${s.port}/film.mkv").build()).execute().close()
            fail("an internet server with an unchecked certificate opened")
        } catch (_: SSLException) {
        }
        assertEquals("no request reached the server", 0, s.requestCount)
    }

    /** 1c. Even the any-certificate client refuses an internet name (a redirect from home to it). */
    @Test fun anyCertificateClientStillRefusesInternetNames() {
        val s = server(selfSigned())
        s.enqueue(MockResponse().setBody("video"))
        s.enqueue(MockResponse().setBody("video"))
        val toLocal = object : Dns { override fun lookup(hostname: String) = listOf(loopback) }
        val permissive = trustAll(toLocal)
        try {
            permissive.newCall(Request.Builder().url("https://media.example.com:${s.port}/").build()).execute().close()
            fail("the any-certificate client opened an internet name")
        } catch (_: SSLException) {
        }
        permissive.newCall(Request.Builder().url("https://jellyfin.local:${s.port}/").build()).execute().use {
            assertEquals(200, it.code)
        }
    }

    private fun trustAll(dns: Dns): OkHttpClient {
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(tm), SecureRandom()) }
        return OkHttpClient.Builder().dns(dns).proxy(java.net.Proxy.NO_PROXY)
            .sslSocketFactory(ctx.socketFactory, tm)
            .hostnameVerifier(LeXiaPlaybackSecurity.localOnlyHostnameVerifier)
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    // --- Headers on redirects ------------------------------------------------------------------

    /** 2. A redirect to another site: no login headers there; User-Agent, Referer, Origin stay. */
    @Test fun loginHeadersDoNotFollowToAnotherSite() {
        val cdn = server()
        cdn.enqueue(MockResponse().setBody("video"))
        val provider = server()
        provider.enqueue(redirectTo("http://127.0.0.1:${cdn.port}/film.mkv"))
        val client = LeXiaPlaybackSecurity.httpClient(providerHeaders)
        val request = Request.Builder().url("http://localhost:${provider.port}/play")
            .apply { providerHeaders.forEach { (k, v) -> header(k, v) } }.build()
        client.newCall(request).execute().use { assertEquals(200, it.code) }
        provider.takeRequest().also { assertEquals("Bearer secret-1", it.getHeader("Authorization")) }
        cdn.takeRequest().also { it.sensitiveGone(); it.harmlessKept() }
    }

    /** Headers given to the client only (not on the request itself) follow the same rule. */
    @Test fun clientHeadersFollowTheSameRule() {
        val cdn = server()
        cdn.enqueue(MockResponse().setBody("video"))
        val provider = server()
        provider.enqueue(redirectTo("http://127.0.0.1:${cdn.port}/film.mkv"))
        LeXiaPlaybackSecurity.httpClient(providerHeaders)
            .newCall(Request.Builder().url("http://localhost:${provider.port}/play").build()).execute().close()
        assertEquals("sid=abc", provider.takeRequest().getHeader("Cookie"))
        cdn.takeRequest().also { it.sensitiveGone(); it.harmlessKept() }
    }

    /** A redirect on the same server keeps every header (providers that need them keep working). */
    @Test fun sameSiteRedirectKeepsEverything() {
        val s = server()
        s.enqueue(redirectTo("/real/film.mkv"))
        s.enqueue(MockResponse().setBody("video"))
        val request = Request.Builder().url("http://localhost:${s.port}/play")
            .apply { providerHeaders.forEach { (k, v) -> header(k, v) } }.build()
        LeXiaPlaybackSecurity.httpClient(providerHeaders).newCall(request).execute().close()
        s.takeRequest()
        val second = s.takeRequest()
        assertEquals("/real/film.mkv", second.path)
        providerHeaders.forEach { (k, v) -> assertEquals(k, v, second.getHeader(k)) }
    }

    /** https → http (here on the same address): the login headers are not sent in the clear. */
    @Test fun noLoginHeadersOnHttpsToHttp() {
        val plain = server()
        plain.enqueue(MockResponse().setBody("video"))
        val secure = server(selfSigned())
        secure.enqueue(redirectTo("http://127.0.0.1:${plain.port}/film.mkv"))
        val request = Request.Builder().url("https://127.0.0.1:${secure.port}/play")
            .apply { providerHeaders.forEach { (k, v) -> header(k, v) } }.build()
        LeXiaPlaybackSecurity.httpClient(providerHeaders).newCall(request).execute().use { assertEquals(200, it.code) }
        plain.takeRequest().also { it.sensitiveGone(); it.harmlessKept() }
    }

    /** 3. HLS through the player's own reader: the playlist and a piece, each redirected to a CDN. */
    @Test fun hlsPlaylistAndPieceRedirectsAreScoped() {
        val cdn = server()
        val provider = server()
        cdn.enqueue(MockResponse().setBody("#EXTM3U\n#EXTINF:4,\nseg1.ts\n"))
        cdn.enqueue(MockResponse().setBody("TSDATA"))
        provider.enqueue(redirectTo("http://127.0.0.1:${cdn.port}/hls/index.m3u8"))
        provider.enqueue(redirectTo("http://127.0.0.1:${cdn.port}/hls/seg1.ts"))
        val factory = LeXiaPlaybackSecurity.httpDataSourceFactory(providerHeaders)
        fun read(path: String): String {
            val source = factory.createDataSource()
            source.open(androidx.media3.datasource.DataSpec(Uri.parse("http://localhost:${provider.port}$path")))
            val buf = ByteArray(1024)
            val out = StringBuilder()
            while (true) {
                val n = source.read(buf, 0, buf.size)
                if (n < 0) break
                out.append(String(buf, 0, n))
            }
            source.close()
            return out.toString()
        }
        assertTrue(read("/index.m3u8").startsWith("#EXTM3U"))
        assertEquals("TSDATA", read("/seg1.ts"))
        repeat(2) { provider.takeRequest().also { r -> assertEquals("sid=abc", r.getHeader("Cookie")) } }
        repeat(2) { cdn.takeRequest().also { it.sensitiveGone(); it.harmlessKept() } }
    }

    @Test fun sameSiteMeansTheRegisteredDomain() {
        fun same(a: String, b: String) = LeXiaPlaybackSecurity.sameSite(a.toHttpUrl(), b.toHttpUrl())
        assertTrue(same("https://api.example.com/a", "https://cdn.example.com/b"))
        assertTrue(same("https://www.site.com.tr/a", "https://cdn.site.com.tr/b"))
        assertFalse(same("https://site.com.tr/a", "https://other.com.tr/b"))
        assertFalse(same("https://example.com/a", "https://example.org/b"))
        assertFalse(same("http://10.0.0.1/a", "http://10.0.0.2/b"))
        assertTrue(same("http://10.0.0.1/a", "http://10.0.0.1:8096/b"))
    }

    @Test fun whichHeadersAreLoginHeaders() {
        listOf("Authorization", "cookie", "X-Api-Key", "X-Auth-Token", "x-session-id", "Proxy-Authorization", "api_key")
            .forEach { assertTrue(it, LeXiaPlaybackSecurity.isSensitiveHeader(it)) }
        listOf("User-Agent", "Referer", "Origin", "Accept", "Accept-Language", "Range", "X-Requested-With")
            .forEach { assertFalse(it, LeXiaPlaybackSecurity.isSensitiveHeader(it)) }
    }
}
