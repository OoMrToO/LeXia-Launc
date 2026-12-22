package tv.lexia.launcher

import com.nuvio.tv.LeXiaSourceProbe
import okhttp3.Dns
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 22 Aralık denetimi, B4 + E1: the source page's first-byte question ([LeXiaSourceProbe]) against real
 * local servers. Redirects between http and https are followed as the player does, the provider's
 * headers never reach another site, and slow, broken or cancelled questions end in time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SourceProbeTest {
    private val servers = mutableListOf<MockWebServer>()
    private val loopback: InetAddress = InetAddress.getByName("127.0.0.1")

    /** Every name is this machine: real domain names without the internet. */
    private val here = object : Dns { override fun lookup(hostname: String) = listOf(loopback) }

    private val secrets = mapOf(
        "Authorization" to "Basic dXNlcjpwYXNz",
        "Cookie" to "sid=abc",
        "X-Api-Key" to "key-2",
        "X-Debrid-Token" to "tok-3",
        "Username" to "ali",
        "Password" to "gizli",
        "X-Custom-Thing" to "ours-only"
    )
    private val harmless = mapOf(
        "Referer" to "https://provider.example/",
        "Origin" to "https://provider.example",
        "User-Agent" to "LeXiaTest/1"
    )

    @After fun stop() { servers.forEach { runCatching { it.shutdown() } } }

    private fun server(https: HandshakeCertificates? = null): MockWebServer = MockWebServer().also { s ->
        https?.let { s.useHttps(it.sslSocketFactory(), false) }
        s.start(loopback, 0)
        servers += s
    }

    /** As a server at home makes for itself: opened at a home address only. */
    private fun selfSigned() = HandshakeCertificates.Builder()
        .heldCertificate(HeldCertificate.Builder().commonName("nas").addSubjectAlternativeName("nas.local").build()).build()

    private fun redirect(url: String, code: Int = 302) = MockResponse().setResponseCode(code).setHeader("Location", url)
    private fun video() = MockResponse().setResponseCode(206).setHeader("Content-Type", "video/mp4").setBody("v")

    private fun ask(url: String, headers: Map<String, String> = secrets + harmless, stepMs: Long = 5_000, totalMs: Long = 10_000) =
        LeXiaSourceProbe(url, headers, stepMs, totalMs, here).answers()

    private fun MockWebServer.asked(): RecordedRequest = takeRequest(5, TimeUnit.SECONDS)!!

    private fun RecordedRequest.has(all: Map<String, String>) = all.forEach { (k, v) -> assertEquals(k, v, getHeader(k)) }

    private fun RecordedRequest.nothingSecret() {
        secrets.forEach { (k, v) ->
            assertNull("$k went to another site", getHeader(k))
            assertFalse("$k's value went to another site", headers.toString().contains(v))
        }
        has(harmless)
    }

    // --- B4: redirects ---------------------------------------------------------------------------

    @Test fun httpToHttpsIsFollowedWithEveryHeaderOnTheSameSite() {
        val secure = server(selfSigned())
        secure.enqueue(video())
        val plain = server()
        plain.enqueue(redirect("https://127.0.0.1:${secure.port}/film.mp4"))
        assertTrue(ask("http://127.0.0.1:${plain.port}/play"))
        plain.asked().also { it.has(secrets + harmless); assertEquals("bytes=0-0", it.getHeader("Range")) }
        secure.asked().also { it.has(secrets + harmless); assertEquals("bytes=0-0", it.getHeader("Range")) }
    }

    @Test fun httpsToHttpIsFollowedWithoutSecrets() {
        val plain = server()
        plain.enqueue(video())
        val secure = server(selfSigned())
        secure.enqueue(redirect("http://127.0.0.1:${plain.port}/film.mp4"))
        assertTrue(ask("https://127.0.0.1:${secure.port}/play"))
        secure.asked().has(secrets)
        plain.asked().nothingSecret()
    }

    @Test fun everyRedirectCodeAndARelativeAddress() {
        for (code in listOf(300, 301, 302, 303, 307, 308)) {
            val s = server()
            s.enqueue(redirect("../real/film.mp4", code))
            s.enqueue(video())
            assertTrue("$code", ask("http://localhost:${s.port}/a/b/play"))
            s.asked()
            s.asked().also { assertEquals("/a/real/film.mp4", it.path); it.has(secrets) }
        }
    }

    @Test fun badRedirectsAreNoAnswer() {
        val s = server()
        s.enqueue(MockResponse().setResponseCode(302))
        assertFalse("no address", ask("http://localhost:${s.port}/"))
        s.enqueue(redirect("rtmp://localhost/film"))
        assertFalse("not http", ask("http://localhost:${s.port}/"))
        val loop = server()
        loop.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest) = redirect("/again")
        }
        assertFalse("round and round", ask("http://localhost:${loop.port}/"))
        assertEquals(21, loop.requestCount)
    }

    /** Over https the internet's certificates are still checked: nothing is sent to a wrong one. */
    @Test fun aRedirectToAnUncheckedInternetServerIsRefused() {
        val fake = server(selfSigned())
        fake.enqueue(video())
        val plain = server()
        plain.enqueue(redirect("https://media.example.com:${fake.port}/film.mp4"))
        assertFalse(ask("http://www.example.com:${plain.port}/play"))
        assertEquals(0, fake.requestCount)
    }

    // --- E1: whose headers -----------------------------------------------------------------------

    @Test fun anotherDomainGetsNoSecret() {
        val cdn = server()
        cdn.enqueue(video())
        val provider = server()
        provider.enqueue(redirect("http://cdn.other-site.com:${cdn.port}/film.mp4"))
        assertTrue(ask("http://www.example.com:${provider.port}/play"))
        provider.asked().has(secrets)
        cdn.asked().nothingSecret()
    }

    /** Names that only look alike are other sites. */
    @Test fun lookAlikeDomainsGetNoSecret() {
        for ((mine, other) in listOf("example.com" to "example.com.evil.net", "example.com" to "notexample.com",
            "site.com.tr" to "baska.com.tr", "a.github.io" to "b.github.io")) {
            val cdn = server()
            cdn.enqueue(video())
            val provider = server()
            provider.enqueue(redirect("http://$other:${cdn.port}/film.mp4"))
            assertTrue(ask("http://$mine:${provider.port}/play"))
            cdn.asked().nothingSecret()
        }
    }

    /** The provider's Host goes with the rest on its own site, as in the player. */
    @Test fun theSameDomainsOtherServerGetsThemWithTheGivenHost() {
        val cdn = server()
        cdn.enqueue(video())
        val provider = server()
        provider.enqueue(redirect("http://cdn.example.com:${cdn.port}/film.mp4"))
        assertTrue(ask("http://www.example.com:${provider.port}/play", secrets + harmless + ("Host" to "www.example.com")))
        assertEquals("www.example.com", provider.asked().getHeader("Host"))
        cdn.asked().also { it.has(secrets + harmless); assertEquals("www.example.com", it.getHeader("Host")) }
    }

    /**
     * Asked here and opened by the player's own client, with a Host given by the provider: does the film
     * open, and which Host did its server see?
     */
    private fun askedAndPlayed(start: () -> Pair<String, MockWebServer>): Pair<Pair<Boolean, String?>, Pair<Boolean, String?>> {
        val given = secrets + harmless + ("Host" to "www.example.com")
        fun seen(film: MockWebServer) = film.asked().getHeader("Host")?.replace(":${film.port}", "")
        val (url, film) = start()
        val asked = ask(url, given) to seen(film)
        val (url2, film2) = start()
        val played = com.nuvio.tv.LeXiaPlaybackSecurity.httpClient(given).newBuilder().dns(here).build()
            .newCall(okhttp3.Request.Builder().url(url2).apply { given.forEach { (k, v) -> header(k, v) } }.build())
            .execute().use { it.isSuccessful } to seen(film2)
        return asked to played
    }

    /** A server that knows only [name]; every other Host is a wrong address there. */
    private fun knowsOnly(name: String) = server().apply {
        dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                if (request.getHeader("Host")?.substringBefore(':') == name) video() else MockResponse().setResponseCode(421)
        }
    }

    private fun sentTo(name: String, film: MockWebServer): Pair<String, MockWebServer> {
        val provider = server().apply { enqueue(redirect("http://$name:${film.port}/film.mp4")) }
        return "http://www.example.com:${provider.port}/play" to film
    }

    /** The film opens in the player: the question must not call it dead. */
    @Test fun aServerThatWantsTheGivenHostAnswersAsInThePlayer() {
        val (asked, played) = askedAndPlayed { sentTo("cdn.example.com", knowsOnly("www.example.com")) }
        assertEquals(true to "www.example.com", played)
        assertEquals(played, asked)
    }

    /** The film does not open in the player: the question must not choose it. */
    @Test fun aServerThatRefusesTheGivenHostIsNoAnswerAsInThePlayer() {
        val (asked, played) = askedAndPlayed { sentTo("cdn.example.com", knowsOnly("cdn.example.com")) }
        assertEquals(false to "www.example.com", played)
        assertEquals(played, asked)
    }

    /** Another site is asked by its own name, as in the player, and gets no secret. */
    @Test fun anotherSiteIsAskedByItsOwnName() {
        val (asked, played) = askedAndPlayed { sentTo("cdn.other.net", server().apply { enqueue(video()) }) }
        assertEquals(true to "cdn.other.net", asked)
        assertEquals(played, asked)
        val film = server().apply { enqueue(video()) }
        assertTrue(ask(sentTo("cdn.other.net", film).first, secrets + harmless + ("Host" to "www.example.com")))
        film.asked().nothingSecret()
    }

    /** Back on the first site through another one, and from https down to http: no given Host, no secret. */
    @Test fun theGivenHostDoesNotComeBackEither() {
        val given = secrets + harmless + ("Host" to "www.example.com")
        val back = server().apply { enqueue(video()) }
        val other = server().apply { enqueue(redirect("http://cdn.example.com:${back.port}/film.mp4")) }
        assertTrue(ask(sentTo("other.net", other).first, given))
        back.asked().also { it.nothingSecret(); assertEquals("cdn.example.com:${back.port}", it.getHeader("Host")) }

        val plain = server().apply { enqueue(video()) }
        val secure = server(selfSigned()).apply { enqueue(redirect("http://127.0.0.1:${plain.port}/film.mp4")) }
        assertTrue(ask("https://127.0.0.1:${secure.port}/play", given))
        assertEquals("www.example.com", secure.asked().getHeader("Host"))
        plain.asked().also { it.nothingSecret(); assertEquals("127.0.0.1:${plain.port}", it.getHeader("Host")) }
    }

    /**
     * Where one site ends (the public suffix list): the same answer from the question asked here and from
     * the player's own client, for every pair. Shared hosts whose customers get a name each are apart.
     */
    @Test fun theBorderOfASiteIsThePlayersBorder() {
        val pairs = listOf(
            Triple("www.example.com", "cdn.example.com", true),
            Triple("example.com", "a.b.example.com", true),
            Triple("www.site.com.tr", "cdn.site.com.tr", true),
            Triple("WWW.Example.COM", "cdn.example.com", true),
            Triple("a.one.github.io", "b.one.github.io", true),
            Triple("site.com.tr", "com.tr", false),
            Triple("one.co.uk", "two.co.uk", false),
            Triple("one.vercel.app", "two.vercel.app", false),
            Triple("one.workers.dev", "two.workers.dev", false),
            Triple("one.pages.dev", "two.pages.dev", false),
            Triple("one.r2.dev", "two.r2.dev", false),
            Triple("one.duckdns.org", "two.duckdns.org", false),
            Triple("d1.cloudfront.net", "d2.cloudfront.net", false),
            Triple("one.herokuapp.com", "herokuapp.com", false),
            Triple("example.com", "xn--exmple-cua.com", false),
            Triple("example.com", "127.0.0.1", false),
            Triple("nas", "nas2", false)
        )
        for ((mine, other, same) in pairs) {
            fun cookieAt(ask: (String) -> Unit): String? {
                val cdn = server().apply { enqueue(video()) }
                val provider = server().apply { enqueue(redirect("http://$other:${cdn.port}/film.mp4")) }
                ask("http://$mine:${provider.port}/play")
                assertEquals("sid=abc", provider.asked().getHeader("Cookie"))
                return cdn.asked().getHeader("Cookie")
            }
            val expected = if (same) "sid=abc" else null
            assertEquals("$mine to $other, asked", expected, cookieAt { assertTrue(ask(it)) })
            assertEquals("$mine to $other, played", expected, cookieAt {
                com.nuvio.tv.LeXiaPlaybackSecurity.httpClient(secrets + harmless).newBuilder().dns(here).build()
                    .newCall(okhttp3.Request.Builder().url(it).build()).execute().close()
            })
        }
    }

    /** Which headers another site may see: the question and the player agree on every one. */
    @Test fun anotherSiteSeesTheSameHeadersAsFromThePlayer() {
        val given = secrets + harmless + mapOf("X-Requested-With" to "XMLHttpRequest", "Sec-Fetch-Mode" to "no-cors",
            "Accept" to "*/*", "Accept-Language" to "tr", "Cache-Control" to "no-cache", "X-Playback-Session-Id" to "s-1", "Sec-Auth" to "a-1")
        fun atTheOther(ask: (String) -> Unit): Map<String, String?> {
            val cdn = server().apply { enqueue(video()) }
            val provider = server().apply { enqueue(redirect("http://other.net:${cdn.port}/film.mp4")) }
            ask("http://www.example.com:${provider.port}/play")
            provider.asked().has(given)
            val got = cdn.asked().also { it.nothingSecret() }
            return given.keys.associateWith { got.getHeader(it) }
        }
        val asked = atTheOther { assertTrue(ask(it, given)) }
        val played = atTheOther {
            com.nuvio.tv.LeXiaPlaybackSecurity.httpClient(given).newBuilder().dns(here).build()
                .newCall(okhttp3.Request.Builder().url(it).build()).execute().close()
        }
        assertEquals(played, asked)
        assertEquals("XMLHttpRequest", asked["X-Requested-With"])
        assertNull(asked["Sec-Auth"])
    }

    /** http → https → http: once it was secure, the secrets do not go back into the clear, as in the player. */
    @Test fun aSecureStepIsNotUndone() {
        val last = server().apply { enqueue(video()) }
        val secure = server(selfSigned()).apply { enqueue(redirect("http://127.0.0.1:${last.port}/film.mp4")) }
        val first = server().apply { enqueue(redirect("https://127.0.0.1:${secure.port}/s")) }
        assertTrue(ask("http://127.0.0.1:${first.port}/play"))
        first.asked().has(secrets)
        secure.asked().has(secrets)
        last.asked().nothingSecret()
    }

    /** A cookie a site sets while redirecting is not carried on. */
    @Test fun aCookieSetOnTheWayIsNotPassedOn() {
        val cdn = server().apply { enqueue(video()) }
        val provider = server()
        provider.enqueue(redirect("http://cdn.example.com:${cdn.port}/film.mp4").addHeader("Set-Cookie", "way=1; Domain=example.com"))
        assertTrue(ask("http://www.example.com:${provider.port}/play", emptyMap()))
        assertNull(cdn.asked().getHeader("Cookie"))
    }

    /** provider → another site → provider: the way back was the other site's choice. */
    @Test fun secretsDoNotComeBackAfterAnotherSite() {
        val provider = server()
        val other = server()
        provider.enqueue(redirect("http://other.net:${other.port}/x"))
        other.enqueue(redirect("http://www.example.com:${provider.port}/logout"))
        provider.enqueue(video())
        assertTrue(ask("http://www.example.com:${provider.port}/play"))
        provider.asked().has(secrets)
        other.asked().nothingSecret()
        provider.asked().nothingSecret()
    }

    @Test fun aRefererWithAPasswordStaysHome() {
        val cdn = server()
        cdn.enqueue(video())
        val provider = server()
        provider.enqueue(redirect("http://other.net:${cdn.port}/film.mp4"))
        assertTrue(ask("http://ali:gizli@www.example.com:${provider.port}/play", mapOf("Referer" to "http://ali:gizli@www.example.com/")))
        cdn.asked().also { assertNull(it.getHeader("Referer")); assertFalse(it.headers.toString().contains("gizli")) }
    }

    // --- An address and headers as add-ons write them ------------------------------------------------

    /** What the player makes of [url] and [given] before it opens them (PlayerMediaSourceFactory.normalizePlaybackRequest). */
    @Suppress("UNCHECKED_CAST")
    private fun asThePlayerCleans(url: String, given: Map<String, String>): Pair<String, Map<String, String>> {
        val factory = Class.forName("com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory").getField("Companion").get(null)
        val clean = factory.javaClass.methods.first { it.name.startsWith("normalizePlaybackRequest") }.invoke(factory, url, given)
        fun part(name: String) = clean.javaClass.getMethod(name).invoke(clean)
        return part("getUrl") as String to part("getHeaders") as Map<String, String>
    }

    private fun plays(url: String, given: Map<String, String>): Boolean {
        val (address, headers) = asThePlayerCleans(url, given)
        return com.nuvio.tv.LeXiaPlaybackSecurity.httpClient(headers).newBuilder().dns(here).build()
            .newCall(okhttp3.Request.Builder().url(address).build()).execute().use { it.isSuccessful }
    }

    /** A letter no header can carry: a Referer is written as an address, another header is left out, the film opens. */
    @Test fun turkishLettersInAHeaderAreCleanedAsInThePlayer() {
        val s = server().apply { repeat(2) { enqueue(video()) } }
        val url = "http://www.example.com:${s.port}/play"
        val given = mapOf("Referer" to "https://provider.example/şahin", "X-Title" to "Şahin", "X-Kept" to "ok", "User-Agent" to "LeXiaTest/1")
        assertTrue(plays(url, given))
        val played = s.asked()
        assertTrue(ask(url, given))
        val asked = s.asked()
        assertEquals("https://provider.example/%C5%9Fahin", asked.getHeader("Referer"))
        assertNull(asked.getHeader("X-Title"))
        assertEquals("ok", asked.getHeader("X-Kept"))
        for (name in given.keys) assertEquals(name, played.getHeader(name), asked.getHeader(name))
    }

    /** A name and password in the address are the sign-in, as in the player; they are not in what is asked. */
    @Test fun aNameAndPasswordInTheAddressSignInAsInThePlayer() {
        val s = server()
        s.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                if (request.getHeader("Authorization") == okhttp3.Credentials.basic("ali", "gi:zli")) video() else MockResponse().setResponseCode(401)
        }
        val url = "http://ali:gi%3Azli@www.example.com:${s.port}/play?a=1"
        assertTrue(plays(url, harmless))
        s.asked()
        assertTrue(ask(url, harmless))
        s.asked().also { it.has(harmless); assertEquals("/play?a=1", it.path) }
        // A sign-in the provider gave itself goes before the address's, in both.
        val own = mapOf("Authorization" to "Bearer own")
        assertFalse(plays(url, own))
        s.asked()
        assertFalse(ask(url, own))
        assertEquals("Bearer own", s.asked().getHeader("Authorization"))
    }

    /** That sign-in is a secret like the others: not to another site, not after it, not from https to http. */
    @Test fun aSignInFromTheAddressStaysHome() {
        fun RecordedRequest.noSignIn() {
            assertNull(getHeader("Authorization"))
            assertNull(getHeader("Cookie"))
            assertFalse(headers.toString().contains("gizli"))
        }
        val signIn = okhttp3.Credentials.basic("ali", "gizli")
        val given = harmless + ("Cookie" to "sid=abc")
        val back = server().apply { enqueue(video()) }
        val other = server().apply { enqueue(redirect("http://www.example.com:${back.port}/film.mp4")) }
        val provider = server().apply { enqueue(redirect("http://other.net:${other.port}/x")) }
        assertTrue(ask("http://ali:gizli@www.example.com:${provider.port}/play", given))
        assertEquals(signIn, provider.asked().getHeader("Authorization"))
        other.asked().also { it.noSignIn(); it.has(harmless) }
        back.asked().noSignIn()

        val plain = server().apply { enqueue(video()) }
        val secure = server(selfSigned()).apply { enqueue(redirect("http://127.0.0.1:${plain.port}/film.mp4")) }
        assertTrue(ask("https://ali:gizli@127.0.0.1:${secure.port}/play", given))
        assertEquals(signIn, secure.asked().getHeader("Authorization"))
        plain.asked().noSignIn()
    }

    // --- What counts as an answer ------------------------------------------------------------------

    @Test fun onlyVideoCounts() {
        val s = server()
        fun says(r: MockResponse): Boolean { s.enqueue(r); return ask("http://localhost:${s.port}/") }
        assertTrue(says(video()))
        assertTrue("no type said", says(MockResponse().setBody("v")))
        assertFalse(says(MockResponse().setHeader("Content-Type", "Text/HTML; charset=utf-8").setBody("<html>")))
        for (code in listOf(401, 404, 410, 500, 503)) assertFalse("$code", says(MockResponse().setResponseCode(code)))
        assertFalse("not an address", ask("ftp://localhost/film"))
    }

    /** As the player: a server that refuses a browser's name is asked once more with a player's. */
    @Test fun aRefusedBrowserNameIsAskedAsAPlayer() {
        val s = server()
        s.enqueue(MockResponse().setResponseCode(403))
        s.enqueue(video())
        assertTrue(ask("http://localhost:${s.port}/", emptyMap()))
        assertTrue(s.asked().getHeader("User-Agent")!!.startsWith("Mozilla/"))
        assertFalse(s.asked().getHeader("User-Agent")!!.startsWith("Mozilla/"))
    }

    // --- Time limits, a broken line, cancel ----------------------------------------------------------

    private fun <T> took(work: () -> T): Pair<T, Long> {
        val from = System.nanoTime()
        return work() to TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - from)
    }

    @Test fun aSilentServerEndsAtTheStepLimit() {
        val s = server()
        s.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val (ok, ms) = took { ask("http://localhost:${s.port}/", stepMs = 500, totalMs = 20_000) }
        assertFalse(ok)
        assertTrue("$ms", ms in 400..8_000)
    }

    /** Each step is quick enough by itself; the chain as a whole is not. */
    @Test fun aSlowChainEndsAtTheWholeLimit() {
        val s = server()
        s.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest) = redirect("/again").setHeadersDelay(300, TimeUnit.MILLISECONDS)
        }
        val (ok, ms) = took { ask("http://localhost:${s.port}/", stepMs = 20_000, totalMs = 1_000) }
        assertFalse(ok)
        assertTrue("$ms", ms in 800..4_500)
        assertTrue("${s.requestCount}", s.requestCount in 2..4)
    }

    @Test fun aBrokenLineIsNoAnswer() {
        val s = server()
        // Again and again: OkHttp may ask a dropped line once more.
        repeat(4) { s.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }
        assertFalse(ask("http://localhost:${s.port}/"))
        val closed = java.net.ServerSocket(0).use { it.localPort }
        assertFalse(ask("http://localhost:$closed/"))
    }

    @Test fun cancelEndsItAtOnceAndForGood() {
        val s = server()
        s.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val probe = LeXiaSourceProbe("http://localhost:${s.port}/", emptyMap(), 30_000, 30_000, here)
        val said = AtomicBoolean(true)
        val t = Thread { said.set(probe.answers()) }.apply { start() }
        s.asked()
        val (_, ms) = took { probe.cancel(); t.join(10_000) }
        assertFalse(t.isAlive)
        assertFalse(said.get())
        assertTrue("$ms", ms < 5_000)

        // Cancelled before it began: nothing is asked.
        s.enqueue(video())
        val before = s.requestCount
        assertFalse(LeXiaSourceProbe("http://localhost:${s.port}/", emptyMap(), 5_000, 5_000, here).run { cancel(); answers() })
        assertEquals(before, s.requestCount)
    }

    // --- The page ------------------------------------------------------------------------------------

    /** Leaving a race (a key, another film, a started source, the page closing) drops its questions. */
    @Test fun thePageDropsItsQuestionsWithTheRace() {
        val page = org.robolectric.Robolectric.buildActivity(MediaSourcePickerActivity::class.java).get()
        val c = MediaSourcePickerActivity::class.java
        fun method(name: String, vararg of: Class<*>) = c.getDeclaredMethod(name, *of).apply { isAccessible = true }
        fun stream(s: MockWebServer) = MediaStream(addonName = "A", name = "N", description = "", url = "http://localhost:${s.port}/v",
            headers = emptyMap(), subtitles = emptyList(), fileName = "", sizeBytes = 0)
        c.getDeclaredField("status").apply { isAccessible = true }.set(page, android.widget.TextView(page))
        val probes = c.getDeclaredField("probes").apply { isAccessible = true }.get(page) as List<*>
        val a = server().apply { enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)) }
        val b = server().apply { enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)) }
        method("race", MediaStream::class.java, MediaStream::class.java).invoke(page, stream(a), stream(b))
        a.asked()
        b.asked()
        val out = probes.toList().map { it as LeXiaSourceProbe }
        assertEquals(2, out.size)
        method("endRace").invoke(page)
        assertTrue(probes.isEmpty())
        val state = LeXiaSourceProbe::class.java.getDeclaredField("cancelled").apply { isAccessible = true }
        val end = System.currentTimeMillis() + 5_000
        while (out.any { !state.getBoolean(it) } && System.currentTimeMillis() < end) Thread.sleep(10)
        assertTrue(out.all { state.getBoolean(it) })
        // Neither the dropped questions nor the race's own time limit starts a film now.
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(10, TimeUnit.SECONDS)
        assertNull(c.getDeclaredField("playing").apply { isAccessible = true }.get(page))
    }
}
