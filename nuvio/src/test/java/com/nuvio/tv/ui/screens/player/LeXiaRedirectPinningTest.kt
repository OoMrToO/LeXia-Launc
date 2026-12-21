package com.nuvio.tv.ui.screens.player

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * RedirectPinningDataSource in LeXia's cases beyond upstream's own tests: redirect chains, signed
 * addresses, LeXia's wider list of login headers (LeXiaPlaybackSecurity), HTTP errors, and every
 * opened connection closed.
 */
class LeXiaRedirectPinningTest {
    private val file = ByteArray(256 * 1024) { (it * 17 + 3).toByte() }
    private val server = MockWebServer()
    private val other = MockWebServer()
    private val redirectorHits = AtomicInteger()
    private val cdnPaths = CopyOnWriteArrayList<String>()
    @Volatile private var playStatus = 302
    @Volatile private var playTarget: String = "/hop"
    @Volatile private var cdnStatus = 0

    private fun uriOf(url: String): Uri = mockk(relaxed = true) {
        every { this@mockk.toString() } returns url
        every { host } returns url.substringAfter("://").substringBefore('/').substringBefore(':')
        every { path } returns "/" + url.substringAfter("://").substringAfter('/', "")
        every { getQueryParameter(any()) } returns null
    }

    private fun cdn(request: RecordedRequest): MockResponse {
        cdnPaths += request.path.orEmpty()
        if (cdnStatus != 0) return MockResponse().setResponseCode(cdnStatus)
        val range = request.getHeader("Range") ?: return MockResponse().setBody(Buffer().write(file))
        val parts = range.removePrefix("bytes=").split("-")
        val from = parts[0].toInt()
        val to = minOf(parts.getOrNull(1)?.toIntOrNull() ?: (file.size - 1), file.size - 1)
        return MockResponse().setResponseCode(206)
            .setHeader("Content-Range", "bytes $from-$to/${file.size}")
            .setBody(Buffer().write(file, from, to - from + 1))
    }

    @Before fun setUp() {
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers { uriOf(firstArg()) }
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/play") -> {
                        redirectorHits.incrementAndGet()
                        if (playStatus in 300..399) MockResponse().setResponseCode(playStatus).setHeader("Location", playTarget)
                        else MockResponse().setResponseCode(playStatus)
                    }
                    // The first redirect leads to a second one.
                    path == "/hop" -> MockResponse().setResponseCode(302).setHeader("Location", "/cdn/movie.mkv?sig=a%2Fb%3D&exp=1766300000")
                    else -> cdn(request)
                }
            }
        }
        other.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = cdn(request)
        }
        server.start()
        other.start()
    }

    @After fun tearDown() {
        server.shutdown()
        other.shutdown()
        unmockkStatic(Log::class)
        unmockkStatic(Uri::class)
    }

    /** Counts what the pinning layer opens and closes underneath. */
    private class Counting(private val inner: DataSource.Factory) : DataSource.Factory {
        val opens = AtomicInteger()
        val closes = AtomicInteger()
        override fun createDataSource(): DataSource {
            val source = inner.createDataSource()
            return object : DataSource by source {
                override fun addTransferListener(transferListener: TransferListener) = source.addTransferListener(transferListener)
                override fun open(dataSpec: DataSpec): Long { opens.incrementAndGet(); return source.open(dataSpec) }
                override fun close() { closes.incrementAndGet(); source.close() }
            }
        }
    }

    private val counting = Counting(OkHttpDataSource.Factory(OkHttpClient()))

    private fun factory(headers: Map<String, String> = emptyMap()) =
        RedirectPinningDataSource.Factory(counting, server.url("/play").toString(), headers)

    private fun read(factory: DataSource.Factory, position: Long, length: Long = 4_096L): ByteArray {
        val source = factory.createDataSource()
        val spec = DataSpec.Builder().setUri(uriOf(server.url("/play").toString()))
            .setPosition(position).setLength(length).build()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        try {
            source.open(spec)
            while (true) {
                val n = source.read(buffer, 0, buffer.size)
                if (n == C.RESULT_END_OF_INPUT) break
                out.write(buffer, 0, n)
            }
        } finally {
            source.close()
        }
        return out.toByteArray()
    }

    private fun expected(position: Long, length: Long = 4_096L) =
        file.copyOfRange(position.toInt(), (position + length).toInt())

    @Test fun aRedirectChainIsPinnedAtItsEnd() {
        val f = factory()
        assertArrayEquals(expected(0), read(f, 0))
        assertArrayEquals(expected(100_000), read(f, 100_000))
        assertArrayEquals(expected(200_000), read(f, 200_000))
        // The redirector and the hop once; then straight to the file.
        assertEquals(1, redirectorHits.get())
        assertEquals(3, cdnPaths.size)
    }

    @Test fun aSignedAddressIsReusedExactly() {
        val f = factory()
        read(f, 0)
        read(f, 50_000)
        val signed = "/cdn/movie.mkv?sig=a%2Fb%3D&exp=1766300000"
        assertEquals(listOf(signed, signed), cdnPaths.toList())
    }

    @Test fun leXiaLoginHeadersAreNotCarriedToAnotherSite() {
        for (header in listOf("Cookie", "X-Api-Key", "X-Session-Token", "Proxy-Authorization")) {
            redirectorHits.set(0)
            playTarget = other.url("/movie.mkv").toString()
            val f = factory(mapOf(header to "secret"))
            read(f, 0)
            read(f, 100_000)
            // Another site: no pin, every open goes through the redirector (and its checks) again.
            assertEquals("$header", 2, redirectorHits.get())
        }
    }

    @Test fun aLoginHeaderOnTheSameSiteStillPins() {
        playTarget = "/cdn/movie.mkv"
        val f = factory(mapOf("Authorization" to "Bearer secret"))
        read(f, 0)
        read(f, 100_000)
        assertEquals(1, redirectorHits.get())
    }

    @Test fun plainHeadersStillPinAcrossSites() {
        playTarget = other.url("/movie.mkv").toString()
        val f = factory(mapOf("User-Agent" to "LeXia", "Referer" to "https://example.org/"))
        read(f, 0)
        read(f, 100_000)
        assertEquals(1, redirectorHits.get())
    }

    @Test fun aRedirectorErrorIsReportedAndNothingIsPinned() {
        playStatus = 500
        val f = factory()
        repeat(2) {
            try {
                read(f, 0)
                fail("a 500 must reach the player")
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                assertEquals(500, e.responseCode)
            }
        }
        assertEquals(2, redirectorHits.get())
        assertTrue(cdnPaths.isEmpty())
    }

    @Test fun aMissingTargetIsReportedAndNotPinned() {
        cdnStatus = 404
        val f = factory()
        repeat(2) {
            try {
                read(f, 0)
                fail("a 404 must reach the player")
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                assertEquals(404, e.responseCode)
            }
        }
        // No pin from a failed open: the redirector is asked each time.
        assertEquals(2, redirectorHits.get())
    }

    @Test fun everyOpenedConnectionIsClosed() {
        val f = factory()
        read(f, 0)
        read(f, 100_000)
        // A pinned target that has gone: one failed open, the fallback, both closed.
        cdnStatus = 410
        runCatching { read(f, 150_000) }
        cdnStatus = 0
        read(f, 150_000)
        // 1 + 1 + (failed pin + failed fallback) + 1 opens, each one closed.
        assertEquals(5, counting.opens.get())
        assertEquals(counting.opens.get(), counting.closes.get())
        val source = f.createDataSource()
        source.close()
        source.close()
        assertNull(source.uri)
    }
}
