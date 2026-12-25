package com.nuvio.tv

/**
 * Where the film really played last, for a source that takes over from another ("Kaynak", a switch by LeXia itself)
 * and does not know. Plain Kotlin, the clock passed in.
 */
internal class LeXiaPlace {
    var at = 0L
        private set

    private var lowSince = -1L

    fun played(position: Long, now: Long) {
        if (position > at || position >= START_MS) {
            at = position
            lowSince = -1L
            return
        }
        // Near the beginning: another source stands there for a moment before the player says it is another. Only
        // when it goes on is it the viewer, who went back.
        if (lowSince < 0) lowSince = now
        if (now - lowSince >= STEADY_MS) at = position
    }

    fun forget() {
        at = 0L
        lowSince = -1L
    }

    companion object {
        /** A source that begins earlier than this began anew. */
        const val START_MS = 20_000L
        const val STEADY_MS = 3_000L
    }
}
