package com.nuvio.tv.ui.screens.player

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A film's chapters over a real connection: asked again after a passing fault, keys never to another site (31 Aralık). */
class LeXiaChapterRetryTest {

    private fun size(n: Int) = byteArrayOf(0x10, (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
    private fun el(id: Long, body: ByteArray): ByteArray {
        val name = generateSequence(id) { it ushr 8 }.takeWhile { it > 0 }.map { it.toByte() }.toList().reversed().toByteArray()
        return name + size(body.size) + body
    }

    private fun chapter(ms: Int, name: String): ByteArray {
        val ns = ms * 1_000_000L
        val time = ByteArray(8) { (ns ushr (56 - 8 * it)).toByte() }
        return el(0xB6, el(0x91, time) + el(0x80, el(0x85, name.toByteArray())))
    }

    /** The chapters are past the first read, so they need a second one. */
    private val film: ByteArray = run {
        val chapters = el(0x1043A770, el(0x45B9, chapter(0, "Bir") + chapter(60_000, "İki")))
        val gap = 300 * 1024
        fun seekHead(at: Int) = el(0x114D9B74, el(0x4DBB, el(0x53AB, byteArrayOf(0x10, 0x43, 0xA7.toByte(), 0x70)) + el(0x53AC, byteArrayOf((at shr 24).toByte(), (at shr 16).toByte(), (at shr 8).toByte(), at.toByte()))))
        val filler = el(0xEC, ByteArray(gap))
        val at = seekHead(0).size + filler.size
        el(0x1A45DFA3, byteArrayOf()) + el(0x18538067, seekHead(at) + filler + chapters)
    }

    private fun piece(r: RecordedRequest): MockResponse {
        val (from, to) = r.getHeader("Range")!!.removePrefix("bytes=").split('-').map { it.toInt() }
        val end = minOf(to, film.size - 1)
        return MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $from-$end/${film.size}")
            .setBody(Buffer().write(film, from, end - from + 1))
    }

    @Test
    fun aPassingFaultIsAskedAgain() {
        MockWebServer().use { server ->
            var asked = 0
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    if (asked++ == 0) MockResponse().setResponseCode(503) else piece(request)
            }
            val found = runBlocking { MatroskaChapterLoader.load(server.url("/film.mkv").toString(), emptyMap()) }
            assertEquals(2, found.size)
        }
    }

    @Test
    fun aKeyOfTheSitesOwnDoesNotGoWithTheSecondRead() {
        MockWebServer().use { home ->
            MockWebServer().use { away ->
                val got = java.util.Collections.synchronizedList(ArrayList<RecordedRequest>())
                away.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse { got += request; return piece(request) }
                }
                val there = away.url("/film.mkv").newBuilder().host("127.0.0.1").build()
                home.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(302).setHeader("Location", there)
                }
                val from = home.url("/film.mkv").newBuilder().host("localhost").build().toString()
                val found = runBlocking { MatroskaChapterLoader.load(from, mapOf("X-Site-Key" to "gizli", "Referer" to "https://site.example/")) }
                assertEquals(2, found.size)
                assertEquals(true, got.size >= 2)
                got.forEach {
                    assertNull(it.getHeader("X-Site-Key"))
                    assertEquals("https://site.example/", it.getHeader("Referer"))
                }
            }
        }
    }
}
