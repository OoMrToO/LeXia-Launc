package com.nuvio.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How far the TV is turned down, for "TV hoparlörü modu" (1 Ocak). */
class LeXiaTvVolumeTest {
    @Test fun theLowerTheMore() {
        assertEquals(0f, LeXiaTvVolume.quiet(100, 100), 0f)
        assertEquals(0f, LeXiaTvVolume.quiet(30, 100), 0f)
        assertEquals(1f, LeXiaTvVolume.quiet(8, 100), 0.001f)
        assertEquals(1f, LeXiaTvVolume.quiet(2, 100), 0f)
        val steps = (1..100).map { LeXiaTvVolume.quiet(it, 100) }
        assertTrue(steps.zipWithNext().all { (a, b) -> a >= b })
        // TVs of 15 steps too.
        assertEquals(0f, LeXiaTvVolume.quiet(5, 15), 0f)
        assertTrue(LeXiaTvVolume.quiet(2, 15) in 0.5f..1f)
    }

    /** 0 is a TV that is silent or one that does not tell: nothing is made of it. */
    @Test fun whatIsNotToldIsNotGuessed() {
        assertEquals(0f, LeXiaTvVolume.quiet(0, 100), 0f)
        assertEquals(0f, LeXiaTvVolume.quiet(5, 0), 0f)
        assertEquals(0f, LeXiaTvVolume.quiet(-1, 100), 0f)
    }

    /** A TV that says the same number whatever is heard never moved: only one that did is believed. */
    @Test fun onlyATvWhoseNumberMovedIsBelieved() {
        val never = LeXiaTvVolume.Told()
        repeat(5) { assertEquals(0f, never.heard(5, 100), 0f) }
        val moved = LeXiaTvVolume.Told()
        moved.heard(20, 100)
        assertEquals(1f, moved.heard(5, 100), 0f)
        assertEquals(0f, moved.heard(40, 100), 0f)
        // Silent in between is no change of a TV that tells.
        val muted = LeXiaTvVolume.Told()
        muted.heard(5, 100); muted.heard(0, 100)
        assertEquals(0f, muted.heard(5, 100), 0f)
        // Known from another day.
        assertEquals(1f, LeXiaTvVolume.Told(last = 20).heard(5, 100), 0f)
        assertEquals(1f, LeXiaTvVolume.Told(last = 5, moves = true).heard(5, 100), 0f)
    }
}
