package tv.lexia.launcher

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.nuvio.tv.LeXiaPlaybackSecurity
import com.nuvio.tv.LeXiaPlayerActivity
import com.nuvio.tv.LeXiaWithheld
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.net.InetAddress
import java.util.Collections

/**
 * 22 Aralık: when a source does not open because a header stayed home after a redirect, LeXia says
 * which site refused and which header (its name only), and says so in no other case. Real local
 * servers: `localhost` is the provider's site, `127.0.0.1` another one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WithheldHeaderTest {
    private val loopback: InetAddress = InetAddress.getByName("127.0.0.1")
    private val servers = mutableListOf<MockWebServer>()
    private val cookie = mapOf("Cookie" to "sid=cok-gizli-1")
    private val login = mapOf("Authorization" to "Bearer cok-gizli-2")
    private val own = mapOf("X-Film-Key" to "cok-gizli-3")
    private val harmless = mapOf("Referer" to "https://provider.example/yol-gizli", "User-Agent" to "LeXiaTest/1")
    private val refused = "HTTP 403 [ERROR_CODE_IO_BAD_HTTP_STATUS]"

    @After fun stop() { servers.forEach { runCatching { it.shutdown() } } }

    private class Site(val server: MockWebServer, val asked: MutableList<RecordedRequest>) {
        fun other(path: String) = "http://127.0.0.1:${server.port}$path"
        fun home(path: String) = "http://localhost:${server.port}$path"
    }

    private fun site(answer: (RecordedRequest) -> MockResponse): Site {
        val seen = Collections.synchronizedList(mutableListOf<RecordedRequest>())
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse { seen += request; return answer(request) }
        }
        s.start(loopback, 0)
        servers += s
        return Site(s, seen)
    }

    private fun to(url: String) = MockResponse().setResponseCode(302).setHeader("Location", url)
    private fun code(n: Int) = MockResponse().setResponseCode(n)
    private fun ok() = MockResponse().setBody("film")
    private fun wants(names: Set<String>, other: Int = 403) = { r: RecordedRequest -> if (names.all { r.getHeader(it) != null }) ok() else code(other) }

    /** The status a reader of the player gets at [url]. */
    private fun read(from: DataSource.Factory, url: String): Int {
        val source = from.createDataSource()
        return try {
            source.open(DataSpec.Builder().setUri(Uri.parse(url)).build()); 200
        } catch (e: HttpDataSource.InvalidResponseCodeException) { e.responseCode } finally { source.close() }
    }

    private fun reader(headers: Map<String, String>) = LeXiaPlaybackSecurity.httpDataSourceFactory(headers)

    /** The way a film is read over several connections (PlayerMediaSourceFactory). */
    private fun pieces(headers: Map<String, String>, film: String) =
        OkHttpDataSource.Factory(LeXiaPlaybackSecurity.homeOnly(LeXiaPlaybackSecurity.httpClient(), film)).setDefaultRequestProperties(headers)

    private fun says(film: String, site: String, vararg names: String) {
        val note = LeXiaWithheld.explains(film, refused)
        assertNotNull("nothing said", note)
        assertEquals(site, note!!.site)
        assertEquals(names.toSet(), note.headers.toSet())
        assertTrue(note.text, site in note.text && names.all { it in note.text } && "403" in note.text)
    }

    // --- The eight losses of the 22 Aralık audit -----------------------------------------------------

    @Test fun aHeaderOfItsOwnMissedByAnotherSite() {
        for (way in listOf(false, true)) {
            val cdn = site(wants(own.keys))
            val home = site { to(cdn.other("/film")) }
            val film = home.home("/play$way")
            assertEquals(403, read(if (way) pieces(own, film) else reader(own), film))
            says(film, "127.0.0.1", "X-Film-Key")
        }
    }

    @Test fun aSeekAskedStraightFromTheOtherSite() {
        val cdn = site { if (it.path == "/film") ok() else code(403) }
        val home = site { to(cdn.other("/film")) }
        val film = home.home("/play")
        val from = pieces(own, film)
        assertEquals(200, read(from, film))
        assertNull(LeXiaWithheld.of(film))
        assertEquals(403, read(from, cdn.other("/film?part=2")))
        says(film, "127.0.0.1", "X-Film-Key")
    }

    @Test fun awayAndBackAgain() {
        for (given in listOf(cookie, login, own)) {
            lateinit var home: Site
            val gate = site { to(home.home("/film")) }
            home = site { if (it.path == "/play") to(gate.other("/gate")) else wants(given.keys)(it) }
            val film = home.home("/play")
            assertEquals(403, read(reader(given), film))
            says(film, "localhost", given.keys.single())
        }
    }

    @Test fun thePiecesOfAListThatMovedToAnotherSite() {
        for (given in listOf(cookie, login, own)) {
            val cdn = site { if (it.path == "/list") ok() else wants(given.keys)(it) }
            val home = site { if (it.path == "/master") ok() else to(cdn.other("/list")) }
            val film = home.home("/master")
            val from = reader(given)
            assertEquals(200, read(from, film))
            assertEquals(200, read(from, home.home("/variant")))
            assertEquals(403, read(from, cdn.other("/piece1")))
            says(film, "127.0.0.1", given.keys.single())
        }
    }

    @Test fun severalHeadersAreAllNamedAndTheHarmlessOnesAreNot() {
        val cdn = site { code(401) }
        val home = site { to(cdn.other("/film")) }
        val film = home.home("/play")
        assertEquals(401, read(reader(cookie + login + own + harmless), film))
        val note = LeXiaWithheld.explains(film, "HTTP 401 Unauthorized [ERROR_CODE_IO_BAD_HTTP_STATUS]")!!
        assertEquals(setOf("Cookie", "Authorization", "X-Film-Key"), note.headers.toSet())
        assertEquals(401, note.code)
    }

    /** The other engine follows redirects by itself: its way is walked first, and that counts. */
    @Test fun theOtherEnginesWalk() {
        val cdn = site(wants(cookie.keys))
        val home = site { to(cdn.other("/film")) }
        val film = home.home("/play")
        LeXiaPlaybackSecurity.walk(film, cookie)
        assertNotNull(LeXiaWithheld.explains(film, "HTTP error 403 Forbidden"))
    }

    // --- Nothing is said when the rule is not the reason ----------------------------------------------

    @Test fun aRefusalAtItsOwnSiteSaysNothing() {
        val home = site { if (it.path == "/hop") to("/film") else code(403) }
        for (path in listOf("/play", "/hop")) {
            assertEquals(403, read(reader(cookie + login + own), home.home(path)))
            assertNull(LeXiaWithheld.of(home.home(path)))
        }
    }

    @Test fun onlyHarmlessHeadersOrNoneSayNothing() {
        val cdn = site { code(403) }
        val home = site { to(cdn.other("/film")) }
        for ((i, given) in listOf(harmless, emptyMap(), mapOf("Host" to "provider.example"), mapOf("host" to "provider.example")).withIndex()) {
            val film = home.home("/play$i")
            assertEquals(403, read(reader(given), film))
            assertNull("$given", LeXiaWithheld.of(film))
        }
    }

    @Test fun anotherKindOfAnswerSaysNothing() {
        for (n in listOf(400, 404, 410, 416, 429, 500, 503)) {
            val cdn = site { code(n) }
            val home = site { to(cdn.other("/film")) }
            val film = home.home("/play")
            assertEquals(n, read(reader(cookie), film))
            assertNull("$n", LeXiaWithheld.of(film))
        }
    }

    @Test fun aFilmThatOpensWithoutItSaysNothing() {
        val cdn = site { ok() }
        val home = site { to(cdn.other("/film")) }
        val film = home.home("/play")
        assertEquals(200, read(reader(cookie + own), film))
        assertNull(LeXiaWithheld.of(film))
    }

    @Test fun theSameAddressOpeningLaterTakesItBack() {
        var n = 403
        val cdn = site { if (n == 200) ok() else code(n) }
        val home = site { to(cdn.other("/film")) }
        val film = home.home("/play")
        read(reader(cookie), film)
        assertNotNull(LeXiaWithheld.of(film))
        n = 200
        assertEquals(200, read(reader(cookie), film))
        assertNull(LeXiaWithheld.of(film))
    }

    @Test fun aFilmThatPlayedOrAnotherFilmHasNoNote() {
        val cdn = site { code(403) }
        val home = site { if (it.path == "/other") code(403) else to(cdn.other("/film")) }
        val film = home.home("/play")
        read(reader(cookie), film)
        read(reader(cookie), home.home("/other"))
        assertNull(LeXiaWithheld.explains(home.home("/other"), refused))
        assertNull(LeXiaWithheld.explains(home.home("/never-asked"), refused))
        assertNull(LeXiaWithheld.explains(null, refused))
        LeXiaWithheld.forget(film)
        assertNull(LeXiaWithheld.explains(film, refused))
    }

    /** The film failed for another reason after all: the player's own message decides. */
    @Test fun anotherReasonForTheFailureIsNotCoveredUp() {
        val cdn = site { code(403) }
        val home = site { to(cdn.other("/film")) }
        val film = home.home("/play")
        read(reader(cookie), film)
        for (error in listOf(
            "HTTP 404 Not Found [ERROR_CODE_IO_BAD_HTTP_STATUS]", "HTTP error 500 Server Error",
            "Unable to connect [ERROR_CODE_IO_NETWORK_CONNECTION_FAILED]", "MediaCodecVideoRenderer [ERROR_CODE_DECODING_FAILED]",
            LeXiaPlayerActivity.REASON_TIMEOUT, LeXiaPlayerActivity.REASON_WRONG, "", null,
            // Another refusal than the one noted, and messages that name no HTTP answer at all.
            "HTTP 401 Unauthorized [ERROR_CODE_IO_BAD_HTTP_STATUS]", "Yedek motor bu kaynağı açamadı", "Kaynak oynatılamadı",
            "SocketTimeoutException: timeout", "Decoder init failed: c2.test.avc.decoder",
            // The first engine's refusal and then the other engine's own reason, in one message.
            "HTTP 403 [ERROR_CODE_IO_BAD_HTTP_STATUS]\n\nHTTP error 404 Not Found",
            "HTTP 403 [ERROR_CODE_IO_BAD_HTTP_STATUS]\n\nDecoder init failed [ERROR_CODE_DECODER_INIT_FAILED]",
            "HTTP error 403 Forbidden\n\nconnection timed out"
        )) assertNull("$error", LeXiaWithheld.explains(film, error))
        for (error in listOf(refused, "HTTP error 403 Forbidden")) assertNotNull(error, LeXiaWithheld.explains(film, error))
    }

    // --- A note belongs to the film's last answer (22 Aralık) ---------------------------------------------

    /** Refused elsewhere once, now refused at its own site, with every header given: another reason. */
    @Test fun aLaterRefusalAtItsOwnSiteDropsTheOldNote() {
        var leads = true
        val cdn = site { code(403) }
        val home = site { if (leads) to(cdn.other("/film")) else code(403) }
        val film = home.home("/play")
        val from = reader(cookie)
        assertEquals(403, read(from, film))
        assertNotNull(LeXiaWithheld.explains(film, refused))
        leads = false
        assertEquals(403, read(from, film))
        assertNull(LeXiaWithheld.explains(film, refused))
    }

    /** The same for a later opening without any header: nothing was kept back this time. */
    @Test fun aLaterOpeningWithNothingKeptBackDropsTheOldNote() {
        val cdn = site { code(403) }
        val home = site { to(cdn.other("/film")) }
        val film = home.home("/play")
        assertEquals(403, read(reader(cookie), film))
        assertEquals(403, read(reader(harmless), film))
        assertNull(LeXiaWithheld.explains(film, refused))
    }

    /** A later answer of another kind ends the note too, also when a 403 is reported afterwards. */
    @Test fun aLaterOtherAnswerDropsTheOldNote() {
        var n = 403
        val cdn = site { code(n) }
        val home = site { to(cdn.other("/film")) }
        val film = home.home("/play")
        assertEquals(403, read(reader(cookie), film))
        n = 503
        assertEquals(503, read(reader(cookie), film))
        assertNull(LeXiaWithheld.of(film))
    }

    /** The way to the refusal (the redirect itself) is no answer: the note of a repeated refusal stays. */
    @Test fun theSameRefusalAgainKeepsTheNote() {
        val cdn = site { code(403) }
        val home = site { to(cdn.other("/film")) }
        val film = home.home("/play")
        repeat(2) { assertEquals(403, read(reader(cookie), film)); says(film, "127.0.0.1", "Cookie") }
    }

    /** One film's note is neither shown for nor removed by another film that uses the same server. */
    @Test fun filmsOnTheSameServerKeepTheirOwnNotes() {
        val cdn = site { if (it.path == "/a") code(403) else code(404) }
        val home = site { to(cdn.other(it.path!!)) }
        assertEquals(403, read(reader(cookie), home.home("/a")))
        assertEquals(404, read(reader(cookie), home.home("/b")))
        says(home.home("/a"), "127.0.0.1", "Cookie")
        assertNull(LeXiaWithheld.explains(home.home("/b"), refused))
    }

    /** What is known is said as known, the reason only as possible. */
    @Test fun theReasonIsOnlySaidToBePossible() {
        val note = LeXiaWithheld.Note("example.com", 403, listOf("Cookie"))
        assertEquals("example.com (HTTP 403)  ·  Güvenlik nedeniyle gönderilmeyen başlık: Cookie. Bu durum hataya neden olmuş olabilir.", note.text)
        assertEquals("example.com (HTTP 403)", note.short)
    }

    // --- Nothing secret is written, nothing else goes out -----------------------------------------------

    @Test fun noValueNoAddressAndNoNewHeader() {
        ShadowLog.clear()
        val given = cookie + login + own + harmless
        val cdn = site { code(403) }
        val home = site { to(cdn.other("/klasor-gizli/film.mp4?token=adres-gizli")) }
        val film = home.home("/play?key=adres-gizli")
        read(reader(given), film)
        val note = LeXiaWithheld.explains(film, refused)!!
        val said = note.text + note.toString() + note.headers + note.site
        for (secret in listOf("gizli", "sid=", "Bearer", "token=", "key=", "http://", "/", ":${cdn.server.port}")) assertFalse("$secret in $said", secret in said)
        assertFalse(ShadowLog.getLogs().any { "gizli" in it.msg.orEmpty() })
        home.asked.single().let { r -> given.forEach { (k, v) -> assertEquals(v, r.getHeader(k)) } }
        cdn.asked.toList().forEach { r ->
            (cookie + login + own).keys.forEach { assertNull(it, r.getHeader(it)) }
            harmless.forEach { (k, v) -> assertEquals(v, r.getHeader(k)) }
        }
    }

    /** A site's name can carry a user's key in front (key.cdn.example.com): only the site itself is said. */
    @Test fun onlyTheRegisteredNameAndPlainHeaderNames() {
        assertEquals("example.com", LeXiaWithheld.siteName("u-gizli42.cdn.example.com"))
        assertEquals("10.0.0.5", LeXiaWithheld.siteName("10.0.0.5"))
        assertEquals(listOf("Cookie", "X-Key"), LeXiaWithheld.names(listOf("cookie", "Cookie", "x-key", "bad name=gizli", "A".repeat(80))))
    }

    // --- Ayarlar › Son hata -----------------------------------------------------------------------------

    @Test fun keptForSonHataApartFromTheCrashRecord() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        App.crashFile(app).writeText("çökme")
        assertNull(WithheldRecord.read(app))
        WithheldRecord.write(app, "a.com izin vermedi")
        assertTrue(WithheldRecord.read(app)!!.endsWith("a.com izin vermedi"))
        assertEquals("çökme", App.crashFile(app).readText())
        WithheldRecord.delete(app)
        assertNull(WithheldRecord.read(app))
        assertTrue(App.crashFile(app).exists())
    }
}
