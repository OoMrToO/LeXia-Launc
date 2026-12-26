// LeXia's own (not Nuvio code): whether the player's picture moves, for LeXia's screensaver.
package com.nuvio.tv

import com.nuvio.tv.ui.screens.player.PlayerUiState

internal object LeXiaRest {
    /**
     * The film plays, or loads by itself. Not when the viewer paused it (a paused film may still be loading
     * ahead), when it failed, or when it stopped on a question or at its end.
     */
    fun moves(st: PlayerUiState, pausedByViewer: Boolean): Boolean = when {
        st.error != null -> false
        st.isPlaying -> true
        pausedByViewer || st.showPauseOverlay -> false
        else -> st.isBuffering || st.showLoadingOverlay
    }
}
