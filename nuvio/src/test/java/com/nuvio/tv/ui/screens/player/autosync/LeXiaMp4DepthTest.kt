package com.nuvio.tv.ui.screens.player.autosync

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

/**
 * 29 Aralık: an MP4 file's boxes are read one inside the other, and nothing said how deep. One made with a hundred
 * thousand of them ran the reader out of stack, an error nobody catches: LeXia would close as the film opened.
 */
class LeXiaMp4DepthTest {
    private fun box(type: String, vararg inside: ByteArray): ByteArray {
        val size = 8 + inside.sumOf { it.size }
        return ByteBuffer.allocate(size).putInt(size).put(type.toByteArray()).also { b -> inside.forEach { b.put(it) } }.array()
    }

    /** [depth] boxes, each holding only the next. */
    private fun nested(depth: Int): ByteArray {
        val b = ByteBuffer.allocate(depth * 8)
        for (i in 0 until depth) b.putInt((depth - i) * 8).put("minf".toByteArray())
        return b.array()
    }

    /** A film with one subtitle track, [depth] boxes deep. */
    private fun film(depth: Int): ByteArray {
        val hdlr = box("hdlr", ByteArray(8) + "text".toByteArray() + ByteArray(13))
        return box("ftyp", "isom".toByteArray() + ByteArray(4)) +
            box("moov", box("trak", box("mdia", hdlr, nested(depth))))
    }

    private fun load(bytes: ByteArray): Pair<Any?, Int> {
        val asked = AtomicInteger()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked.incrementAndGet()
                val (from, to) = Regex("bytes=(\\d+)-(\\d*)").find(request.getHeader("Range") ?: "bytes=0-")!!.destructured
                val start = from.toInt()
                val end = minOf(to.toIntOrNull() ?: Int.MAX_VALUE, bytes.size - 1)
                return MockResponse().setResponseCode(206)
                    .setHeader("Content-Range", "bytes $start-$end/${bytes.size}")
                    .setBody(Buffer().write(bytes, start, end - start + 1))
            }
        }
        server.start()
        return try {
            runBlocking { EmbeddedSubtitleTimelineLoader.load(server.url("/film.mp4").toString()) } to asked.get()
        } finally {
            server.shutdown()
        }
    }

    @Test fun aFileOfAHundredThousandBoxesIsLeftAloneInsteadOfClosingLeXia() {
        val (timeline, asked) = load(film(100_000))
        assertTrue("the file was read", asked > 0)
        assertNull(timeline)
    }

    /** The reader itself: what it makes of [depth] boxes one inside the other. */
    private fun read(depth: Int): Any? {
        val bytes = nested(depth)
        val c = EmbeddedSubtitleTimelineLoader::class.java
        val header = c.declaredMethods.first { it.name == "readMp4BoxHeader" }.apply { isAccessible = true }
            .invoke(EmbeddedSubtitleTimelineLoader, bytes, 0, bytes.size, bytes.size.toLong())
        val parse = c.declaredMethods.first { it.name == "parseMp4Container" }.apply { isAccessible = true }
        val args = listOf(bytes, 0, bytes.size, header, 0).take(parse.parameterCount)
        return parse.invoke(EmbeddedSubtitleTimelineLoader, *args.toTypedArray())
    }

    @Test fun realFilmsAreReadAsBefore() {
        // A film's own are four deep (trak, mdia, minf, stbl).
        assertNotNull(read(4))
        assertNotNull(read(20))
        assertNull(read(1_000))
    }
}
