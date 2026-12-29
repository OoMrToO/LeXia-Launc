package tv.lexia.launcher

import android.app.Application
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 29 Aralık ("Yerli dizilerin fragmanlarını da bizim oynatıcıda açtır"): the channels' own trailers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ChannelTrailersTest {
    private val list = "https://kanaldvod.duhnet.tv/hls/-/I3/us_79_3/us_79_3.smil/playlist.m3u8"
    private val file = "https://httxxkbiqd.erbvr.com/vms/2/11/20/21120d00-eff2/21120d00-eff2_1080p_3000k.mp4"

    @Before fun ready() {
        ChannelTrailers.clearForTests()
    }

    @After fun restore() {
        ready()
        EpisodeTrailers.load(JSONObject())
    }

    private fun series() = JSONObject().put("title", "Uzak Şehir").put("id", 7).put("type", "tv").put("countries", JSONArray(listOf("TR")))
        .put("trailer", "abcdefghijk").put("trailers", JSONArray().put(JSONObject().put("k", "abcdefghijk").put("n", "Fragman")))

    @Test fun theEpisodesOwnPlaysAndTheBellStillKnowsItByYouTubes() {
        val now = System.currentTimeMillis()
        EpisodeTrailers.load(JSONObject().put("episode_trailers", JSONArray().put(JSONObject().put("id", 7).put("video", "OWN79aaaaaa")
            .put("episode", 79).put("part", 3).put("at", now - 1000).put("own", list))))
        val p = Pick.from(series())
        val t = EpisodeTrailers.coming(p, null)!!
        assertEquals("OWN79aaaaaa", t.video)
        assertTrue(ChannelTrailers.mine(t.play))
        val all = EpisodeTrailers.film(p, t).trailers
        assertEquals(listOf(t.play, "OWN79aaaaaa"), all.map { it.key }.take(2))
        // The channel does not answer: the very same one on YouTube.
        OwnTrailers.failed(t.play)
        assertEquals("OWN79aaaaaa", t.play)
    }

    @Test fun aListAndAFileBothPlayInLeXiasPlayer() {
        val a = OwnTrailers.source(ChannelTrailers.key(list))!!
        val b = OwnTrailers.source(ChannelTrailers.key(file))!!
        assertTrue(a.hls && a.turkishAudio && !b.hls && b.turkishAudio)
        assertEquals(file, b.video)
        assertEquals("ProgressiveMediaSource", OwnTrailers.media(b, 1080, hdr = false, quiet = false).javaClass.simpleName)
    }

    @Test fun aSeriesFirstEpisodesStandsBeforeYouTubes() {
        val p = Pick.from(series().put("own", JSONArray().put(JSONObject().put("u", file).put("n", "1. bölüm fragmanı"))))
        assertEquals(listOf("1. bölüm fragmanı", "Fragman"), p.trailers.map { it.label })
        assertEquals(p.trailers[0].key, p.homeTrailer)
        assertFalse("LXC" in p.toJson().getJSONArray("trailers").toString())
    }

    @Test fun onlyTheChannelsOwnServersAreTaken() {
        for (u in listOf("", "http://$file", "https://example.com/a_1920x1080.mp4", "$file?x=1", file.replace("1080p", "720p"))) assertEquals(u, "", ChannelTrailers.key(u))
    }

    @Test fun nobodyElsesTrailerIsAskedFor() {
        // kullanıcı, 29 Aralık: "Dailymotion ve Apple'ı kaldır, eski sistemimi geri getir": what an older list says of them is passed over.
        val p = Pick.from(JSONObject().put("title", "Saplantı").put("id", 744).put("type", "movie").put("trailer", "abcdefghijk")
            .put("trailers", JSONArray().put(JSONObject().put("k", "abcdefghijk").put("n", "Orijinal fragman")))
            .put("dm", JSONArray().put(JSONObject().put("k", "xaaaaa1").put("n", "Türkçe altyazılı fragman")))
            .put("apple", JSONObject().put("u", "https://play-edge.itunes.apple.com/WebObjects/MZPlayLocal.woa/hls/playlist.m3u8?cc=TR&a=1&id=2").put("w", 1912)))
        assertEquals(listOf("abcdefghijk"), p.trailers.map { it.key })
        assertEquals("abcdefghijk", TrailerActivity.bestTrailer(p))
    }
}
