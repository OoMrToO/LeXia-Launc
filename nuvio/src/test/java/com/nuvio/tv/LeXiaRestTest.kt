package com.nuvio.tv

import com.nuvio.tv.ui.screens.player.PlayerUiState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When LeXia's screensaver may come over the player ([LeXiaRest]). */
class LeXiaRestTest {
    private val plays = PlayerUiState(isPlaying = true, isBuffering = false, showLoadingOverlay = false)

    @Test fun aFilmThatPlaysOrLoadsIsLeftAlone() {
        assertTrue(LeXiaRest.moves(plays, false))
        assertTrue(LeXiaRest.moves(PlayerUiState(), false))
        assertTrue(LeXiaRest.moves(plays.copy(isPlaying = false, isBuffering = true), false))
    }

    @Test fun aFilmThatStandsStillIsNot() {
        val still = plays.copy(isPlaying = false)
        assertFalse(LeXiaRest.moves(still, false))
        // Paused while it was still loading ahead.
        assertFalse(LeXiaRest.moves(still.copy(isBuffering = true), true))
        assertFalse(LeXiaRest.moves(still.copy(showPauseOverlay = true, isBuffering = true), false))
        assertFalse(LeXiaRest.moves(still.copy(error = "x", showLoadingOverlay = true), false))
    }
}
