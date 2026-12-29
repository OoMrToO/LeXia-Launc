package com.nuvio.tv

import com.nuvio.tv.core.plugin.PluginManager
import com.nuvio.tv.core.plugin.PluginRuntime
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** What a provider's own code (downloaded, renewed every day) may take of the TV and of the home network. */
class LeXiaPluginGuardTest {
    private val server = MockWebServer()
    private val runtime = PluginRuntime()

    @After fun down() {
        LeXiaPluginGuard.forget()
        server.shutdown()
    }

    /** The provider's fetch(), as its JavaScript reaches it. */
    private fun fetch(address: String): String {
        val m = PluginRuntime::class.java.declaredMethods.single { it.name.startsWith("performNativeFetch") }
        m.isAccessible = true
        return m.invoke(runtime, address, "GET", "{}", "none", "", true, HashSet<Call>()) as String
    }

    private fun managerClient(): OkHttpClient {
        val f = PluginManager::class.java.getDeclaredField("httpClient")
        f.isAccessible = true
        val manager = PluginManager(
            mockk(relaxed = true), runtime, mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true)
        )
        return f.get(manager) as OkHttpClient
    }

    private fun read(client: OkHttpClient): Result<Int> = runCatching {
        client.newCall(Request.Builder().url(server.url("/manifest.json")).build()).execute().use { it.body!!.string().length }
    }

    /**
     * The real engine, on this computer (scripts/quickjs_here.py; left out where it was not made ready). Without a
     * deadline of its own it went on after withTimeout had given up: a processor core busy for ever and one
     * of the ten places for providers gone.
     */
    private fun play(code: String): Result<List<Any>>? {
        val dir = System.getenv("LEXIA_QUICKJS")
        assumeTrue("the engine is not ready here", dir != null)
        for (lib in listOf("liblog.so", "libc.so", "libm.so", "libdl.so")) System.load("$dir/$lib")
        System.setProperty("com.dokar.quickjs.library.path", dir!!)
        System.setProperty("com.dokar.quickjs.library.name", "libquickjs.so")
        val answer = AtomicReference<Result<List<Any>>>()
        thread(isDaemon = true) {
            answer.set(runCatching {
                runBlocking(Dispatchers.IO) { runtime.executePlugin(code, "1", "movie", null, null, "test") }
            })
        }.join(20_000)
        return answer.get()
    }

    @Test fun anEndlessLoopIsStopped() {
        LeXiaPluginGuard.longestMs = 1_500L
        assertNotNull("still running", play("module.exports.getStreams = function() { while (true) {} }"))
    }

    @Test fun anEndlessLoopAfterAWaitIsStopped() {
        LeXiaPluginGuard.longestMs = 1_500L
        assertNotNull("still running", play("module.exports.getStreams = async function() { await null; while (true) {} }"))
    }

    @Test fun anEndlessListDoesNotFillTheMemory() {
        LeXiaPluginGuard.longestMs = 15_000L
        val began = System.nanoTime()
        assertNotNull(play("module.exports.getStreams = function() { var a = []; while (true) a.push('x'.repeat(100000) + a.length) }"))
        assertTrue("only its time stopped it", System.nanoTime() - began < 14_000_000_000L)
    }

    @Test fun anOrdinaryProviderAnswers() {
        val found = play("module.exports.getStreams = async function(id) { return [{ name: 'A', title: 'T', url: 'https://a.example/' + id + '.mp4' }] }")
        assertEquals(1, found!!.getOrThrow().size)
    }

    @Test fun aProviderDoesNotReachTheHomeNetwork() {
        server.enqueue(MockResponse().setBody("the router's page"))
        val answer = fetch(server.url("/admin").toString())
        assertEquals("requests that reached the home device", 0, server.requestCount)
        assertFalse(answer, "router" in answer)
        assertTrue(answer, "\"ok\":false" in answer)
    }

    /** A server the viewer wrote into the provider's settings (a proxy or a disk at home) stays open to it. */
    @Test fun aHomeServerFromTheProvidersOwnSettingsIsReached() {
        LeXiaPluginGuard.homeFrom(mapOf("proxy" to "http://${server.hostName}:${server.port}/", "hd" to true))
        server.enqueue(MockResponse().setBody("from the home server"))
        assertTrue("from the home server" in fetch(server.url("/x").toString()))
    }

    @Test fun whichAddressesAreHome() {
        fun home(ip: String) = LeXiaPluginGuard.isHome(InetAddress.getByName(ip))
        listOf("127.0.0.1", "0.0.0.0", "10.0.0.1", "172.16.4.4", "192.168.1.1", "169.254.1.1", "100.64.0.1", "::1", "fe80::1", "fd00::1", "::ffff:192.168.1.1")
            .forEach { assertTrue(it, home(it)) }
        listOf("1.1.1.1", "172.32.0.1", "192.169.0.1", "100.128.0.1", "2606:4700::1111").forEach { assertFalse(it, home(it)) }
    }

    /** The list and the code of a repository: no Content-Length is said, so only the reading can tell. */
    @Test fun aRepositoryAnswerWithoutAnEndIsNotTakenIntoMemory() {
        server.enqueue(MockResponse().setChunkedBody(Buffer().write(ByteArray(6 * 1024 * 1024) { 'x'.code.toByte() }), 64 * 1024))
        val got = read(managerClient())
        assertTrue("read ${got.getOrNull()} bytes", got.exceptionOrNull() is IOException)
    }

    /** Small on the way, large once unpacked. */
    @Test fun aPackedAnswerIsMeasuredUnpacked() {
        val packed = Buffer()
        java.util.zip.GZIPOutputStream(packed.outputStream()).use { z -> repeat(64) { z.write(ByteArray(1024 * 1024)) } }
        assertTrue(packed.size < 1024 * 1024)
        server.enqueue(MockResponse().setHeader("Content-Encoding", "gzip").setBody(packed))
        val got = read(managerClient())
        assertTrue("read ${got.getOrNull()} bytes", got.exceptionOrNull() is IOException)
    }

    @Test fun anOrdinaryAnswerPassesWhole() {
        server.enqueue(MockResponse().setBody("x".repeat(5 * 1024 * 1024)))
        assertEquals(5 * 1024 * 1024, read(managerClient()).getOrThrow())
        // HEAD only says how large it is; Nuvio's own check reads that.
        server.enqueue(MockResponse().setHeader("Content-Length", "9000000"))
        val head = Request.Builder().url(server.url("/code.js")).head().build()
        assertNotNull(managerClient().newCall(head).execute().use { it.header("Content-Length") })
    }

    /** An add-on's answer (a list of episodes may be several megabytes; one without an end is another matter). */
    @Test fun anAddonsAnswerWithoutAnEndIsNotTakenIntoMemory() {
        val cache = java.nio.file.Files.createTempDirectory("lexia-addon").toFile()
        val context = mockk<android.content.Context>(relaxed = true) { every { cacheDir } returns cache }
        val client = LeXiaNuvio::class.java.getDeclaredMethod("addonClient", android.content.Context::class.java)
            .apply { isAccessible = true }.invoke(LeXiaNuvio, context) as OkHttpClient
        server.enqueue(MockResponse().setBody("x".repeat(12 * 1024 * 1024)))
        assertEquals(12 * 1024 * 1024, read(client).getOrThrow())
        server.enqueue(MockResponse().setChunkedBody(Buffer().write(ByteArray(17 * 1024 * 1024) { 'x'.code.toByte() }), 64 * 1024))
        val got = read(client)
        assertTrue("read ${got.getOrNull()} bytes", got.exceptionOrNull() is IOException)
    }

    /** Asked before every search, to know which providers are television. */
    @Test fun aManifestReadBeforeASearchIsMeasured() {
        val ask = LeXiaLiveSources::class.java.getDeclaredMethod("download", String::class.java).apply { isAccessible = true }
        server.enqueue(MockResponse().setBody("{}"))
        assertEquals("{}", ask.invoke(LeXiaLiveSources, server.url("/manifest.json").toString()))
        server.enqueue(MockResponse().setChunkedBody(Buffer().write(ByteArray(6 * 1024 * 1024) { 'x'.code.toByte() }), 64 * 1024))
        val got = runCatching { ask.invoke(LeXiaLiveSources, server.url("/manifest.json").toString()) as String }
        assertTrue("read ${got.getOrNull()?.length} characters", got.isFailure)
    }

    /** While a film plays: a subtitle without an end would close the film for lack of memory. */
    @Test fun aSubtitleWithoutAnEndIsNotTakenIntoMemory() {
        fun ask(): Result<Int> = runCatching {
            com.nuvio.tv.ui.screens.player.executeSubtitleRequest(Request.Builder().url(server.url("/tr.srt")).build()).use { it.body!!.bytes().size }
        }
        server.enqueue(MockResponse().setBody("x".repeat(3 * 1024 * 1024)))
        assertEquals(3 * 1024 * 1024, ask().getOrThrow())
        server.enqueue(MockResponse().setChunkedBody(Buffer().write(ByteArray(17 * 1024 * 1024) { 'x'.code.toByte() }), 64 * 1024))
        val got = ask()
        assertTrue("read ${got.getOrNull()} bytes", got.exceptionOrNull() is IOException)
    }

    /** A provider's name comes from its repository: with "../" in it its code still lands nowhere but its own folder. */
    @Test fun aProvidersNameDoesNotLeadOutOfItsFolder() {
        val files = java.nio.file.Files.createTempDirectory("lexia-files").toFile()
        java.io.File(files, "shared_prefs").mkdirs()
        val context = mockk<android.content.Context>(relaxed = true) { every { filesDir } returns files }
        val store = com.nuvio.tv.data.local.PluginDataStore(context, LeXiaNuvio.moshi, mockk(relaxed = true), com.nuvio.tv.core.profile.ProfileManager())
        // As PluginManager names them: the repository's own number, then the name in its list.
        val repo = "0b0a0c1e-1111-4222-8333-444455556666"
        for (name in listOf("../../shared_prefs/x", "/../../shared_prefs/x", "a/../../../shared_prefs/x", "/etc/x"))
            runCatching { runBlocking { store.saveScraperCode("$repo:$name", "bad") } }
        assertEquals(emptyList<String>(), files.walkTopDown().filter { it.isFile }.map { it.path }.toList())
        runBlocking { store.saveScraperCode("$repo:good", "ok") }
        assertEquals("ok", runBlocking { store.getScraperCode("$repo:good") })
    }
}
