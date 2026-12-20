package tv.lexia.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The embedded player's captions follow LeXia's rule for its own (15 Aralık: captions in the
 * screensaver only while the trailer is silent; "with the sound on too" was turned down).
 */
class WebCaptionsTest {
    @Test
    fun silentTrailerShowsCaptions() {
        assertTrue(HeroTrailer.captionsOn(wanted = true, autoSound = false, heard = false))
    }

    @Test
    fun soundByItselfHidesThem() {
        assertFalse(HeroTrailer.captionsOn(wanted = true, autoSound = true, heard = false))
    }

    @Test
    fun soundByTheVolumeKeyHidesThem() {
        assertFalse(HeroTrailer.captionsOn(wanted = true, autoSound = false, heard = true))
    }

    @Test
    fun aPageWithoutCaptionsNeverGetsThem() {
        assertFalse(HeroTrailer.captionsOn(wanted = false, autoSound = false, heard = false))
    }
}
