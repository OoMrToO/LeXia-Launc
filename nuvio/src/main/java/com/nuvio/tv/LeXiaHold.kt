package com.nuvio.tv

import androidx.media3.common.Player

/**
 * Keeps a film waiting for a moment (the screen changing to 4K, [LeXiaFourK.screen]): the player
 * starts by itself from several places while it opens, so every start is noted and held back, and
 * given once at the end. [mayPlay]: false when the viewer paused meanwhile or left the page; then
 * the film stays as it is.
 */
class LeXiaHold(private val mayPlay: () -> Boolean) : Player.Listener {
    private var player: Player? = null
    private var wanted = false

    /** Holds [now]; another player than before (built anew) is held in its place. */
    fun follow(now: Player?) {
        if (now === player) return
        player?.let { runCatching { it.removeListener(this) } }
        player = now
        wanted = false
        now ?: return
        now.addListener(this)
        if (now.playWhenReady) {
            wanted = true
            now.playWhenReady = false
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady) return
        val held = player ?: return
        wanted = true
        held.playWhenReady = false
    }

    /** The end of the wait: the film plays if it was to. Again: nothing. */
    fun letGo() {
        val held = player ?: return
        player = null
        runCatching { held.removeListener(this) }
        if (wanted && mayPlay()) runCatching { held.play() }
        wanted = false
    }
}
