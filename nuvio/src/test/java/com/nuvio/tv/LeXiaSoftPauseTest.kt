package com.nuvio.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Yumuşak duraklatma (24 Aralık): the sound goes down for a moment, then the film stops. */
class LeXiaSoftPauseTest {
    private var now = 0L
    private val waiting = ArrayList<Pair<Long, () -> Unit>>()
    private fun run(until: Long) {
        while (true) {
            val next = waiting.filter { it.first <= until }.minByOrNull { it.first } ?: break
            waiting.remove(next)
            now = next.first
            next.second()
        }
        now = until
    }

    private var volume = 1f
    private var playing = true
    private var pausedAt = -1L
    private val heard = ArrayList<Float>()
    private val pause = LeXiaSoftPause { ms, run -> waiting.add(now + ms to run) }
    private fun press(stops: Boolean = true) = pause.then(
        from = volume, set = { volume = it; heard.add(it) }, playing = { playing },
        go = { pausedAt = now; if (stops) playing = false }
    )

    @Test fun downThenPaused() {
        assertTrue(press())
        assertTrue(pause.busy)
        run(1_000)
        // Soon enough to feel at once, quiet by then, and never louder on the way.
        assertTrue("$pausedAt", pausedAt in 60..100)
        assertEquals(heard.sortedDescending(), heard)
        assertTrue("${heard.size} steps", heard.size >= 4)
        assertEquals(0f, heard.last(), 0.001f)
        assertFalse(pause.busy)
    }

    @Test fun theKeyDidSomethingElse() {
        // A button over the film took the key: the film plays on, as loud as before.
        press(stops = false)
        run(1_000)
        assertTrue(playing)
        assertEquals(1f, volume, 0.001f)
    }

    @Test fun pressedWhileTheSoundStillRises() {
        // The film has just begun and is not at full yet: never louder on the way down.
        volume = 0.5f
        press()
        run(1_000)
        assertTrue("$heard", heard.all { it < 0.5f })
        // And had it been for something else, it is not left at half.
        volume = 0.5f; playing = true
        press(stops = false)
        run(2_000)
        assertEquals(1f, volume, 0.001f)
    }

    /** Paused and at once played again: how the sound comes back is the player's own soft start, not a jump to full. */
    @Test fun playedAgainAtOnce() {
        press()
        run(90)
        assertFalse(playing)
        assertFalse("nothing waits once the film stands", pause.busy)
        playing = true
        volume = 0.1f
        run(1_000)
        assertEquals(0.1f, volume, 0.001f)
    }

    @Test fun pressedTwiceInOneMoment() {
        press()
        run(30)
        assertFalse(press())
        run(1_000)
        assertEquals(1, waiting.size + if (pausedAt >= 0) 1 else 0)
        assertEquals(0f, volume, 0.001f)
    }
}
