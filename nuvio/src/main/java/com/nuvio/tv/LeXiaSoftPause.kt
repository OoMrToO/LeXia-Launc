package com.nuvio.tv

/**
 * Yumuşak duraklatma (24 Aralık): cut at once, the sound of a paused film ended with a hard edge.
 * It goes down first, in under a tenth of a second, and the film stops then; the player brings it
 * up again as softly when the film goes on. Levels are shares of the film's own (1: full).
 * [later] runs something after so many ms.
 */
class LeXiaSoftPause(private val later: (Long, () -> Unit) -> Unit) {
    /** Between the key and the pause: what else sets the sound's level waits. */
    var busy = false
        private set

    /**
     * Quiet, then [go] (the pause itself). [from]: how loud it is now; [set] sets it. False: one is
     * on its way already. Still [playing] a moment after, the key was for something else on the
     * screen, and the sound is full again.
     */
    fun then(from: Float, set: (Float) -> Unit, playing: () -> Boolean, go: () -> Unit): Boolean {
        if (busy) return false
        busy = true
        for (i in 1..STEPS) later(i * STEP_MS) { set(from * (STEPS - i) / STEPS) }
        later(STEPS * STEP_MS + 10L) {
            go()
            // It stands: played again at once, its sound comes back by the player's own soft start.
            if (!playing()) busy = false
            else later(BACK_MS) {
                busy = false
                if (playing()) set(1f)
            }
        }
        return true
    }

    private companion object {
        const val STEPS = 4
        const val STEP_MS = 18L
        const val BACK_MS = 150L
    }
}
