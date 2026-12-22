package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "İnternetine ağır": which 4K copies are too heavy for the line, and what starts instead of them. */
class LineFitTest {
    private val gb = 1024L * 1024L * 1024L

    @Test fun onlyBig4kCopiesAreHeavy() {
        assertTrue(LineFit.heavy(2160, 60 * gb, 120, series = false))
        assertFalse(LineFit.heavy(2160, 15 * gb, 120, series = false))
        // The same size in a long film needs less each second.
        assertTrue(LineFit.heavy(2160, 40 * gb, 100, series = false))
        assertFalse(LineFit.heavy(2160, 40 * gb, 200, series = false))
        // Full HD is never judged, however big.
        assertFalse(LineFit.heavy(1080, 60 * gb, 90, series = false))
    }

    @Test fun whatIsNotKnownIsNotHeldAgainstACopy() {
        assertFalse(LineFit.heavy(2160, 0, 120, series = false))
        assertFalse(LineFit.heavy(0, 60 * gb, 120, series = false))
        // A film without a length is taken as two hours; an episode without one is not judged.
        assertTrue(LineFit.heavy(2160, 60 * gb, 0, series = false))
        assertFalse(LineFit.heavy(2160, 60 * gb, 0, series = true))
        // The size of a whole season, not of this episode.
        assertFalse(LineFit.heavy(2160, 80 * gb, 50, series = true))
        assertTrue(LineFit.heavy(2160, 25 * gb, 50, series = true))
    }

    private class S(val n: String, val dub: Boolean = true, val res: Int = 2160, val heavy: Boolean = false, val good: Boolean = true)

    private fun order(vararg s: S) = LineFit.lightFirst(s.toList(), { it.heavy }, { it.good }, { it.dub }, { it.res >= 2160 }).map { it.n }

    @Test fun aLight4kThenFullHdComesBeforeAHeavyOne() {
        assertEquals(
            listOf("light4k", "fullhd", "heavy"),
            order(S("heavy", heavy = true), S("fullhd", res = 1080), S("light4k"))
        )
    }

    @Test fun aHeavyOneStillStartsWhenNothingGoodIsLighter() {
        assertEquals(listOf("heavy", "poor"), order(S("heavy", heavy = true), S("poor", res = 480, good = false)))
        // The Turkish sound is not given up for a lighter copy.
        assertEquals(listOf("heavy", "original"), order(S("heavy", heavy = true), S("original", dub = false, res = 1080)))
    }

    @Test fun withoutAHeavyOneNothingMoves() {
        assertEquals(listOf("a", "b", "c"), order(S("a", res = 1080), S("b"), S("c", dub = false)))
        // What came before the heavy one stays where it was.
        assertEquals(listOf("a", "b", "heavy"), order(S("a", res = 1080), S("heavy", heavy = true), S("b")))
    }
}
