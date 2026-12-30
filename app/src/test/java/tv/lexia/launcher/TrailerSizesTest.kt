package tv.lexia.launcher

import android.app.Application
import android.net.Uri
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the player is given of a channel's list of sizes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TrailerSizesTest {
    private val address = "https://kanaldvod.duhnet.tv/hls/-/I3/us_79_3/us_79_3.smil/playlist.m3u8"

    @Test fun withoutTurkishSoundTheOneItWasMadeInIsKept() {
        fun sound(l: String, first: String) = "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",LANGUAGE=\"$l\",NAME=\"$l\",DEFAULT=$first,URI=\"https://a.example.com/$l.m3u8\""
        val list = listOf("#EXTM3U", sound("en", "NO"), sound("de", "YES"), "#EXT-X-STREAM-INF:BANDWIDTH=9,RESOLUTION=1920x1080,CODECS=\"avc1.640028,mp4a.40.2\",AUDIO=\"a\"",
            "https://a.example.com/v.m3u8").joinToString("\n")
        val left = TrailerSizes.trim(list, 1080, false, false) { _, _, _ -> true }
        assertTrue("LANGUAGE=\"de\"" in left && "LANGUAGE=\"en\"" !in left)
    }

    private fun media(group: String, lang: String, more: String = "") =
        "#EXT-X-MEDIA:TYPE=AUDIO,NAME=\"$lang$more\",GROUP-ID=\"$group\",LANGUAGE=\"$lang\",CHANNELS=\"2\"$more,URI=\"https://vod-ap-a.example.com/$group-$lang.m3u8\""

    private fun size(w: Int, h: Int, codecs: String, weight: Int, group: String, range: String = "SDR", carrier: String = "ap") =
        "#EXT-X-STREAM-INF:BANDWIDTH=${weight}00000,AVERAGE-BANDWIDTH=1,CODECS=\"$codecs\",RESOLUTION=${w}x$h,VIDEO-RANGE=$range,AUDIO=\"$group\"\nhttps://vod-$carrier-a.example.com/$w-$weight-$range-$group.m3u8"

    private val list = listOf(
        "#EXTM3U", "#EXT-X-VERSION:6", "#EXT-X-INDEPENDENT-SEGMENTS",
        media("aac", "en"), media("aac", "tr"), media("aac", "tr", ",CHARACTERISTICS=\"public.accessibility.describes-video\""), media("ac3", "en"), media("ac3", "tr"),
        "#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"subs\",LANGUAGE=\"tr\",NAME=\"Türkçe\",URI=\"https://vod-ap-a.example.com/s.m3u8\"",
        size(3840, 1600, "hvc1.2.4.H150,mp4a.40.2", 280, "aac"), size(3840, 1600, "ac-3,hvc1.2.4.H150", 285, "ac3"),
        size(3840, 1600, "hvc1.2.4.H150,mp4a.40.2", 300, "aac", "PQ"), size(3840, 1600, "dvh1.05.06,mp4a.40.2", 301, "aac", "PQ"),
        size(2560, 1066, "hvc1.2.4.H150,mp4a.40.2", 180, "aac"),
        size(1912, 796, "avc1.640028,mp4a.40.2", 135, "aac"), size(1912, 796, "avc1.640028,mp4a.40.2", 72, "aac"), size(1912, 796, "ac-3,avc1.640028", 138, "ac3"),
        size(1912, 796, "avc1.640028,mp4a.40.2", 135, "aac", carrier = "ak"), size(1004, 418, "avc1.64001f,mp4a.40.2", 20, "aac"),
        "#EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=1,RESOLUTION=1912x796,URI=\"https://vod-ap-a.example.com/i.m3u8\""
    ).joinToString("\n")

    private fun read(height: Int, hdr: Boolean = false, quiet: Boolean = false, fits: (String, Int, Int) -> Boolean = { _, _, _ -> true }) =
        HlsPlaylistParser().parse(Uri.parse(address), TrailerSizes.trim(list, height, hdr, quiet, fits).byteInputStream()) as HlsMultivariantPlaylist

    private fun HlsMultivariantPlaylist.sizes() = variants.map { it.url.lastPathSegment!!.removeSuffix(".m3u8") }
    private fun HlsMultivariantPlaylist.sounds() = audios.map { it.url!!.lastPathSegment!!.removeSuffix(".m3u8") }

    @Test fun theSharpestWantedInAllItsWeightsFromOneCarrierInTurkish() {
        val l = read(1080)
        assertEquals(listOf("1912-135-SDR-aac", "1912-72-SDR-aac", "1912-138-SDR-ac3"), l.sizes())
        assertEquals(listOf("aac-tr", "ac3-tr"), l.sounds())
        assertTrue(l.subtitles.isEmpty())
        assertEquals(listOf("2560-180-SDR-aac"), read(1440).sizes())
        assertEquals(listOf("3840-280-SDR-aac", "3840-285-SDR-ac3"), read(2160).sizes())
    }

    @Test fun hdrOnlyWhereItIsWanted() = assertEquals(listOf("3840-300-PQ-aac"), read(2160, hdr = true).sizes())

    @Test fun aSizeTheTvDoesNotPlayIsPassedOver() =
        assertEquals("1912-135-SDR-aac", read(2160, fits = { codec, _, _ -> codec == "avc1" }).sizes()[0])

    @Test fun behindThePagesOnlyASoundWhoseVolumeLeXiaHolds() {
        val l = read(1080, quiet = true)
        assertEquals(listOf("1912-135-SDR-aac", "1912-72-SDR-aac"), l.sizes())
        assertEquals(listOf("aac-tr"), l.sounds())
    }

    @Test fun anotherListIsLeftAsItIs() {
        val media = "#EXTM3U\n#EXTINF:6.0,\na.ts"
        assertEquals(media, TrailerSizes.trim(media, 1080, false, false) { _, _, _ -> true })
    }
}
