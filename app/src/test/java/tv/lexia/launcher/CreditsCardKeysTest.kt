package tv.lexia.launcher

import android.view.KeyEvent
import com.nuvio.tv.ui.screens.player.LeXiaCreditsBack
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The player's "Jenerik" card and the remote (20 Aralık denetimi): it does not take the focus from
 * the controls or the "Girişi atla" button, an OK right after it took the focus is not "Çık", and
 * Geri on it closes the card, not the film.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CreditsCardKeysTest {

    @After
    fun clear() {
        LeXiaCreditsBack.handler = null
    }

    @Test
    fun theCardWaitsForTheControlsAndTheSkipButton() {
        assertTrue(LeXiaCreditsBack.mayTakeFocus(controlsShown = false, skipShown = false))
        assertFalse(LeXiaCreditsBack.mayTakeFocus(controlsShown = true, skipShown = false))
        assertFalse(LeXiaCreditsBack.mayTakeFocus(controlsShown = false, skipShown = true))
    }

    @Test
    fun anOkRightAfterTheCardTookTheFocusIsNotAChoice() {
        val took = 10_000L
        assertFalse(LeXiaCreditsBack.armed(took + 100, took))
        assertFalse(LeXiaCreditsBack.armed(took + LeXiaCreditsBack.OK_GRACE_MS - 1, took))
        assertTrue(LeXiaCreditsBack.armed(took + LeXiaCreditsBack.OK_GRACE_MS, took))
        // Moved to by hand (it never took the focus itself): OK counts at once.
        assertTrue(LeXiaCreditsBack.armed(5L, 0L))
    }

    @Test
    fun geriOnTheCardClosesTheCardOnly() {
        var closed = 0
        assertTrue(LeXiaCreditsBack.onBack(true, KeyEvent.ACTION_DOWN) { closed++ })
        assertEquals(0, closed)
        assertTrue(LeXiaCreditsBack.onBack(true, KeyEvent.ACTION_UP) { closed++ })
        assertEquals(1, closed)
        // Focus elsewhere: Geri is the player's (it leaves the film, as before).
        assertFalse(LeXiaCreditsBack.onBack(false, KeyEvent.ACTION_UP) { closed++ })
        assertEquals(1, closed)
    }

    @Test
    fun noCardNoGeri() {
        assertFalse(LeXiaCreditsBack.take(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)))
        LeXiaCreditsBack.handler = { true }
        assertTrue(LeXiaCreditsBack.take(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)))
    }
}
