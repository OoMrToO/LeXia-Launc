package tv.lexia.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "LeXia Referans": only a source with nothing left to wish for on this TV. */
class ReferenceTest {
    private fun tv(height: Int = 2160, hdr10: Boolean = true, dv: Boolean = false, hevc: Boolean = true, sound: Set<String> = setOf("ac3", "eac3")) =
        TvAbility.Ability(height, hdr10, false, hdr10, dv, hevc, false, TvAbility.Sound(sound, emptySet(), ""))

    private fun tags(res: Int = 2160, hdr: String = "HDR", codec: String = "HEVC", audio: String = "Dolby Digital+", channels: String = "5.1",
                     fallback: Boolean = false, source: String = "WEB-DL") =
        StreamTags(res, hdr, codec, audio, channels, source, "", false, 0L, hdrFallback = fallback)

    private fun earns(t: StreamTags, tv: TvAbility.Ability? = tv(), proven: Boolean = true, fast: Boolean = true, shaky: Boolean = false) =
        Reference.earns(t, tv, proven, fast, shaky)

    @Test fun aPerfectMatchEarnsIt() {
        assertTrue(earns(tags()))
        assertTrue(earns(tags(res = 1080, hdr = ""), tv(height = 1080, hdr10 = false)))
        // Dolby Vision with HDR10 under it on an HDR10 screen.
        assertTrue(earns(tags(hdr = "Dolby Vision", fallback = true)))
    }

    @Test fun theSiteMustHaveProvedItselfHere() {
        assertFalse(earns(tags(), proven = false))
        assertFalse(earns(tags(), fast = false))
        assertFalse(earns(tags(), shaky = true))
        assertFalse(earns(tags(), tv = null))
    }

    @Test fun nothingTheTvCannotDoWell() {
        assertFalse(earns(tags(hdr = "Dolby Vision")))
        assertFalse(earns(tags(audio = "DTS", channels = "5.1")))
        assertFalse(earns(tags(), tv(hevc = false)))
    }

    @Test fun asSharpAsTheScreenNoMoreNoLess() {
        assertFalse(earns(tags(res = 1080)))
        assertFalse(earns(tags(res = 2160, hdr = ""), tv(height = 1080, hdr10 = false)))
    }

    @Test fun hdrAsTheScreenShowsIt() {
        assertFalse(earns(tags(hdr = "")))
        assertFalse(earns(tags(res = 1080, hdr = "HDR"), tv(height = 1080, hdr10 = false)))
    }

    @Test fun surroundSoundOnly() {
        assertFalse(earns(tags(audio = "AAC", channels = "2.0")))
        assertFalse(earns(tags(audio = "Dolby Digital", channels = "2.0")))
        assertTrue(earns(tags(audio = "", channels = "5.1")))
        assertFalse(earns(tags(source = "CAM")))
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class ReferenceFoundTest {
    @Test fun aSiteNeverPlayedHereEarnsNothingYet() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val tv = TvAbility.Ability(2160, true, false, true, false, true, false, TvAbility.Sound(setOf("eac3"), emptySet(), ""))
        val t = StreamTags(2160, "HDR", "HEVC", "Dolby Digital+", "5.1", "WEB-DL", "", false, 0L)
        val s = MediaStream(addonName = "Anthology", name = "Anthology 2160p", description = "2160p HDR HEVC DDP 5.1 WEB-DL",
            url = "https://x.example/a.mkv", headers = emptyMap(), subtitles = emptyList())
        org.junit.Assert.assertNull(Reference.bestOf(listOf(s), "Film", tv, SourceMemory(ctx)))
        org.junit.Assert.assertEquals("4K  ·  HDR  ·  DOLBY DIGITAL+", Reference.line(t))
    }
}
