package tv.lexia.launcher

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The check of another way before switching: playlist, picture kind, a real piece of stream. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiveProbeTest {

    private fun packet(vararg head: Int): ByteArray {
        val p = ByteArray(188) { 0xFF.toByte() }
        head.forEachIndexed { i, v -> p[i] = v.toByte() }
        return p
    }

    /** A TS start: PAT → PMT on PID 0x100 listing H.264 video and AAC sound, then a video packet. */
    private fun ts(videoType: Int = 0x1B): ByteArray {
        val pat = packet(0x47, 0x40, 0x00, 0x10, 0x00, 0x00, 0xB0, 0x0D, 0x00, 0x01, 0xC1, 0x00, 0x00, 0x00, 0x01, 0xE1, 0x00, 0, 0, 0, 0)
        val pmt = packet(
            0x47, 0x41, 0x00, 0x10, 0x00, 0x02, 0xB0, 23, 0x00, 0x01, 0xC1, 0x00, 0x00, 0xE1, 0x01, 0xF0, 0x00,
            videoType, 0xE1, 0x01, 0xF0, 0x00, 0x0F, 0xE1, 0x02, 0xF0, 0x00, 0, 0, 0, 0
        )
        val video = packet(0x47, 0x41, 0x01, 0x10)
        return pat + pmt + video
    }

    private val master = """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,CODECS="avc1.4d401e,mp4a.40.2"
        low/index.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=4000000,RESOLUTION=1920x1080,CODECS="avc1.640028,mp4a.40.2"
        hd/index.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=12000000,RESOLUTION=3840x2160,CODECS="hvc1.2.4.L153,mp4a.40.2"
        uhd/index.m3u8
    """.trimIndent()

    private val livePlaylist = """
        #EXTM3U
        #EXT-X-TARGETDURATION:6
        #EXT-X-MEDIA-SEQUENCE:1200
        #EXTINF:6.0,
        seg1200.ts
        #EXTINF:6.0,
        seg1201.ts
    """.trimIndent()

    private class Net(val pages: Map<String, Pair<Int, ByteArray>>) {
        val asked = ArrayList<String>()
        fun fetch(url: String, h: Map<String, String>, max: Int): LiveProbe.Got? {
            asked.add(url)
            val (code, body) = pages[url] ?: return null
            return LiveProbe.Got(code, body.copyOf(minOf(max, body.size)), url)
        }
    }

    private val all: (String) -> Boolean = { true }

    @Test fun aLiveHlsWithARealPiecePasses() {
        val net = Net(
            mapOf(
                "https://x.tv/master.m3u8" to (200 to master.toByteArray()),
                "https://x.tv/hd/index.m3u8" to (200 to livePlaylist.toByteArray()),
                "https://x.tv/hd/seg1201.ts" to (200 to ts())
            )
        )
        val v = LiveProbe.check("https://x.tv/master.m3u8", emptyMap(), net::fetch, all)
        assertTrue(v.reason, v.ok)
        assertEquals("video/avc", v.video)
        assertEquals("audio/mp4a-latm", v.audio)
        // The 1080 variant (what the player starts with), its newest piece only.
        assertEquals(listOf("https://x.tv/master.m3u8", "https://x.tv/hd/index.m3u8", "https://x.tv/hd/seg1201.ts"), net.asked)
    }

    @Test fun aPictureTheTvCannotDecodeIsRefused() {
        val only4k = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=12000000,RESOLUTION=3840x2160,CODECS=\"hvc1.2.4.L153,mp4a.40.2\"\nuhd.m3u8\n"
        val net = Net(mapOf("https://x.tv/m.m3u8" to (200 to only4k.toByteArray())))
        val v = LiveProbe.check("https://x.tv/m.m3u8", emptyMap(), net::fetch) { it != "video/hevc" }
        assertFalse(v.ok)
        assertEquals("video/hevc", v.video)
        // A TS piece that turns out HEVC is refused as well.
        val net2 = Net(mapOf("http://y/1.ts" to (200 to ts(videoType = 0x24))))
        assertFalse(LiveProbe.check("http://y/1.ts", emptyMap(), net2::fetch) { it != "video/hevc" }.ok)
    }

    @Test fun anEndedOrEmptyOrBrokenStreamIsRefused() {
        val ended = livePlaylist + "\n#EXT-X-ENDLIST\n"
        assertFalse(LiveProbe.check("u", emptyMap(), Net(mapOf("u" to (200 to ended.toByteArray())))::fetch, all).ok)
        assertFalse(LiveProbe.check("u", emptyMap(), Net(mapOf("u" to (200 to "#EXTM3U\n#EXT-X-TARGETDURATION:6\n".toByteArray())))::fetch, all).ok)
        assertFalse("an error page", LiveProbe.check("u", emptyMap(), Net(mapOf("u" to (200 to "<html>blocked</html>".repeat(30).toByteArray())))::fetch, all).ok)
        assertFalse("forbidden", LiveProbe.check("u", emptyMap(), Net(mapOf("u" to (403 to ByteArray(0))))::fetch, all).ok)
        assertFalse("no answer", LiveProbe.check("u", emptyMap(), Net(emptyMap())::fetch, all).ok)
        val net = Net(mapOf("https://x.tv/p.m3u8" to (200 to livePlaylist.toByteArray()), "https://x.tv/seg1201.ts" to (404 to ByteArray(0))))
        assertFalse("the piece is missing", LiveProbe.check("https://x.tv/p.m3u8", emptyMap(), net::fetch, all).ok)
    }

    @Test fun aPlainTsStreamIsCheckedByItsFirstBytes() {
        val v = LiveProbe.check("http://portal/live/1.ts", emptyMap(), Net(mapOf("http://portal/live/1.ts" to (200 to ts())))::fetch, all)
        assertTrue(v.reason, v.ok)
        assertEquals(listOf(0x1B, 0x0F), LiveProbe.tsStreams(ts()))
    }

    @Test fun piecesAreKnownByTheirStart() {
        assertEquals(LiveProbe.Container.TS, LiveProbe.container(ts()))
        // A TS not starting on a packet boundary.
        assertEquals(LiveProbe.Container.TS, LiveProbe.container(byteArrayOf(1, 2, 3) + ts()))
        val fmp4 = byteArrayOf(0, 0, 0, 24) + "styp".toByteArray() + ByteArray(400)
        assertEquals(LiveProbe.Container.FMP4, LiveProbe.container(fmp4))
        assertEquals(LiveProbe.Container.ADTS, LiveProbe.container(byteArrayOf(0xFF.toByte(), 0xF1.toByte()) + ByteArray(300)))
        assertEquals(LiveProbe.Container.UNKNOWN, LiveProbe.container("<html></html>".repeat(40).toByteArray()))
    }

    @Test fun anEncryptedStreamIsJudgedByItsPlaylist() {
        val enc = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n#EXTINF:6,\ns.ts\n"
        val v = LiveProbe.check("u", emptyMap(), Net(mapOf("u" to (200 to enc.toByteArray())))::fetch, all)
        assertTrue(v.ok)
    }

    @Test fun codecNames() {
        assertEquals("video/avc", LiveProbe.mimeOfCodec("avc1.640028"))
        assertEquals("video/hevc", LiveProbe.mimeOfCodec("hev1.1.6.L93.B0"))
        assertEquals("audio/mp4a-latm", LiveProbe.mimeOfCodec("mp4a.40.2"))
        assertEquals("audio/eac3", LiveProbe.mimeOfCodec("ec-3"))
        assertEquals("video/hevc", LiveProbe.mimeOfStreamType(0x24))
        assertEquals("audio/ac3", LiveProbe.mimeOfStreamType(0x81))
    }
}
