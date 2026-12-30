package tv.lexia.launcher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Fragman sesi (24 Aralık): every trailer as loud as the next, the way YouTube's own player evens them out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TrailerLoudnessTest {
    /** An answer of YouTube's player service, as it came on 24 Aralık (the fields that matter here). */
    private fun answer(sound: JSONObject.() -> Unit = {}, audio: JSONObject? = null, hls: Boolean = false) = JSONObject()
        .put("playabilityStatus", JSONObject().put("status", "OK"))
        .put("videoDetails", JSONObject().put("title", "Ray Gunn | Fragman").put("author", "Netflix Türkiye"))
        .apply { if (audio != null) put("playerConfig", JSONObject().put("audioConfig", audio)) }
        .put("streamingData", JSONObject().apply {
            if (hls) put("hlsManifestUrl", "https://h")
            else put("adaptiveFormats", JSONArray()
                .put(JSONObject().put("url", "https://v").put("mimeType", "video/mp4; codecs=\"avc1.640028\"").put("height", 1080).put("width", 1920))
                .put(JSONObject().put("url", "https://a").put("mimeType", "audio/mp4; codecs=\"mp4a.40.2\"").put("bitrate", 129000).apply(sound)))
        })

    private fun level(answer: JSONObject) = YouTubeStreams.pick(answer, "ua", 1080, { true })!!.level

    @Test fun aLoudTrailerComesDownToTheOthers() {
        // 6 dB over YouTube's level: half as loud.
        assertEquals(0.5f, level(answer({ put("loudnessDb", 6.02) })), 0.005f)
        assertEquals(0.892f, level(answer({ put("loudnessDb", 0.99) })), 0.005f)
    }

    @Test fun aQuietOneAndAnUnmeasuredOneStayAsTheyAre() {
        assertEquals(1f, level(answer({ put("loudnessDb", -7.4) })), 0f)
        assertEquals(1f, level(answer()), 0f)
        assertEquals(1f, level(answer(audio = JSONObject())), 0f)
    }

    @Test fun theVideosOwnMeasureWhenTheSoundHasNone() {
        assertEquals(0.5f, level(answer(audio = JSONObject().put("loudnessDb", 6.02))), 0.005f)
        // One of YouTube's apps gets only the measured loudness and the level it is brought to.
        val absolute = JSONObject().put("trackAbsoluteLoudnessLkfs", -8.0).put("loudnessTargetLkfs", -14)
        assertEquals(0.501f, level(answer(audio = absolute)), 0.005f)
        assertEquals(0.501f, level(answer(audio = absolute, hls = true)), 0.005f)
    }

    @Test fun aStrangeMeasureNeverSilencesATrailer() {
        assertEquals(0.1f, level(answer({ put("loudnessDb", 400) })), 0.001f)
        assertEquals(1f, level(answer({ put("loudnessDb", "NaN") })), 0f)
    }

    @Test fun behindThePagesTheSameSoftenedLevel() {
        val loud = TrailerSource("https://v", null, false, "ua", emptyList(), 1080, level = 0.5f)
        assertEquals(HeroTrailer.loud(null) * 0.5f, HeroTrailer.loud(loud), 0.001f)
    }

    /** 29 Aralık ("Eşit ses"). */
    @Test fun theChannelsOwnAreEvenedOutByWhatTheListSays() {
        fun one(name: String) = TrailerSource("https://kanal/$name.mp4", null, false, "ua", emptyList(), 0)
        TrailerLoudness.load(JSONObject().put("loud", JSONObject().put("https://kanal/low.mp4", -24.2).put("https://kanal/loud.mp4", -10.0).put("https://kanal/a.mp4", -16.0)
            .put("https://kanal/still.mp4", -45.0).put("https://kanal/x.mp4", "x").put("https://kanal/3.mp4", 3)))
        try {
            assertEquals(8, TrailerLoudness.told(one("low")).lift)
            assertEquals(1f, TrailerLoudness.told(one("low")).level, 0f)
            assertEquals(0, TrailerLoudness.told(one("loud")).lift)
            assertEquals(0.501f, TrailerLoudness.told(one("loud")).level, 0.005f)
            assertEquals(one("a"), TrailerLoudness.told(one("a")))
            // Hardly to be heard at all: no more than this.
            assertEquals(10, TrailerLoudness.told(one("still")).lift)
            for (n in listOf("x", "3", "unknown")) assertEquals(one(n), TrailerLoudness.told(one(n)))
            // The next list says nothing of it: nothing is kept.
            TrailerLoudness.load(JSONObject().put("loud", JSONObject().put("1", -16)))
            assertEquals(0, TrailerLoudness.told(one("low")).lift)
        } finally {
            TrailerLoudness.clearForTests()
        }
    }

    @Test fun behindThePagesAQuietOneIsHeardAsWell() {
        val quiet = TrailerSource("https://v", null, false, "ua", emptyList(), 1080, lift = 6)
        assertEquals(1f, HeroTrailer.loud(quiet), 0f)
        assertEquals(HeroTrailer.loud(null) * 1.122f, HeroTrailer.loud(quiet.copy(lift = 1)), 0.001f)
    }
}
