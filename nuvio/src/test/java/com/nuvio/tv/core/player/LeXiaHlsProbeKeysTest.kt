package com.nuvio.tv.core.player

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Measuring an m3u8's frame rate asks the sites its list names too: the provider's keys stay at home (31 Aralık). */
class LeXiaHlsProbeKeysTest {
    private val headers = mapOf("Cookie" to "oturum=gizli", "X-Site-Key" to "gizli", "Referer" to "https://site.example/")

    private val context = mockk<Context>(relaxed = true) { every { cacheDir } returns java.nio.file.Files.createTempDirectory("olcum").toFile() }

    private fun answering(got: MutableList<RecordedRequest>, answer: (String) -> String) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            got += request
            return MockResponse().setBody(answer(request.path.orEmpty()))
        }
    }

    /** [list] is the film's list, given the other site's address; what each site was asked for comes back. */
    private fun measure(list: (String) -> String): Pair<List<RecordedRequest>, List<RecordedRequest>> {
        val atHome = java.util.Collections.synchronizedList(ArrayList<RecordedRequest>())
        val away = java.util.Collections.synchronizedList(ArrayList<RecordedRequest>())
        MockWebServer().use { home ->
            MockWebServer().use { other ->
                val there = other.url("/").newBuilder().host("127.0.0.1").build().toString()
                other.dispatcher = answering(away) { "#EXTM3U\n#EXTINF:6,\n${there}parca.ts\n" }
                home.dispatcher = answering(atHome) { path -> if (path.startsWith("/film")) list(there) else "x".repeat(32) }
                val from = home.url("/film.m3u8").newBuilder().host("localhost").build().toString()
                FrameRateUtils.detectFrameRateWithOkHttpProbe(context, from, headers)
            }
        }
        return atHome to away
    }

    private fun keysStayedHome(away: List<RecordedRequest>, asked: String) {
        assertTrue("the other site was asked for $asked: ${away.map { it.path }}", away.any { it.path == asked })
        away.forEach {
            assertNull(it.path, it.getHeader("Cookie"))
            assertNull(it.path, it.getHeader("X-Site-Key"))
            assertEquals("https://site.example/", it.getHeader("Referer"))
        }
    }

    @Test
    fun aPieceOnAnotherSite() {
        val (home, away) = measure { "#EXTM3U\n#EXTINF:6,\n${it}parca.ts\n" }
        keysStayedHome(away, "/parca.ts")
        assertTrue("the provider's own site still gets them", home.isNotEmpty() && home.all { it.getHeader("Cookie") == "oturum=gizli" })
    }

    @Test
    fun aListOnAnotherSite() =
        keysStayedHome(measure { "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n${it}1080.m3u8\n" }.second, "/1080.m3u8")

    @Test
    fun theLockAndTheBeginningOnAnotherSite() {
        keysStayedHome(measure { "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"${it}kilit\"\n#EXTINF:6,\n/parca.ts\n" }.second, "/kilit")
        // The film's own pieces keep their keys while the lock is elsewhere.
        val (home, _) = measure { "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"${it}kilit\"\n#EXTINF:6,\n/parca.ts\n" }
        assertTrue(home.any { it.path == "/parca.ts" && it.getHeader("Cookie") == "oturum=gizli" })
    }
}
