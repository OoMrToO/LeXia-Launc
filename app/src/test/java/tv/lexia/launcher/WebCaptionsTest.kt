package tv.lexia.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** YouTube's own captions in the embedded player: only the last resort, when LeXia's lines ([TrailerWords]) cannot be had. */
class WebCaptionsTest {
    @Test
    fun aSilentTrailerMayShowThem() {
        assertTrue(HeroTrailer.captionsOn(wanted = true, autoSound = false))
    }

    /** They would stand under the home screen's own words; LeXia's wait for the full screen. */
    @Test
    fun soundByItselfHidesThem() {
        assertFalse(HeroTrailer.captionsOn(wanted = true, autoSound = true))
    }

    @Test
    fun aPageWithoutCaptionsNeverGetsThem() {
        assertFalse(HeroTrailer.captionsOn(wanted = false, autoSound = false))
    }
}
