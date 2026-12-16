package com.nuvio.tv

/**
 * How steadily the source the player was opened with played: how long it really played, how many
 * times the picture stopped to load ("takılma") and for how long. The source page learns from it
 * which sites play without stopping (SourceMemory).
 *
 * What is not a stall: the first loading (before the picture first moved), a wait of under
 * [MIN_STALL_MS], the loading right after a jump (a seek: the remote or "Devam et"), loading while
 * the viewer has paused and right after they go on, and anything after another source was chosen
 * in the player (that is not the source being measured).
 *
 * Plain Kotlin with the clock passed in, so it is tested without a TV.
 */
class LeXiaStalls(private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() }) {
    var stalls = 0
        private set
    var stallMs = 0L
        private set
    var playedMs = 0L
        private set

    private var url = ""
    private var off = false
    private var started = false
    private var playingSince = -1L
    private var stallSince = -1L
    private var seekAt = Long.MIN_VALUE / 2

    /**
     * The player's state now. [seeking]: a jump is being made or waited for. [paused]: the viewer
     * paused (a load meanwhile, or as play goes on again, is not the source's stop).
     */
    fun on(streamUrl: String?, playing: Boolean, buffering: Boolean, seeking: Boolean, paused: Boolean = false) {
        if (off) return
        val now = clock()
        val u = streamUrl.orEmpty()
        if (u.isNotEmpty()) {
            if (url.isEmpty()) url = u
            else if (u != url) {
                // Another source: what was measured stays, nothing more is counted.
                close(now)
                off = true
                return
            }
        }
        if (seeking || paused) seekAt = now
        if (paused) stallSince = -1
        if (playing && !buffering) {
            started = true
            endStall(now)
            if (playingSince < 0) playingSince = now
        } else {
            if (playingSince >= 0) {
                playedMs += now - playingSince
                playingSince = -1
            }
            if (buffering && started && stallSince < 0 && now - seekAt > AFTER_SEEK_MS) stallSince = now
            if (!buffering) stallSince = -1
        }
    }

    /** The position jumped by itself or by the remote: what loads now is not a stall. */
    fun seeked() {
        seekAt = clock()
        stallSince = -1
    }

    private fun endStall(now: Long) {
        if (stallSince < 0) return
        val d = now - stallSince
        if (d >= MIN_STALL_MS) {
            stalls++
            stallMs += d
        }
        stallSince = -1
    }

    /** The player closes: a play still going is counted; so is a stall the viewer gave up on. */
    fun close(now: Long = clock()) {
        if (playingSince >= 0) {
            playedMs += now - playingSince
            playingSince = -1
        }
        endStall(now)
    }

    companion object {
        /** A wait shorter than this is not felt as a stop. */
        const val MIN_STALL_MS = 1_000L
        /** Loading within this long after a jump is the jump's, not the source's. */
        const val AFTER_SEEK_MS = 4_000L
    }
}
