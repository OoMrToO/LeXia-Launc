package tv.lexia.launcher

import com.nuvio.tv.LeXiaIntroMemory
import com.nuvio.tv.LeXiaIntroMemory.Sample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Öğrenen Girişi atla": which skips count as an intro, and where it is shown next. */
class LeXiaIntroMemoryTest {
    /** Plays half a second at a time; [jumps]: at this place (ms) the remote goes this far. */
    private fun watch(from: Long, until: Long, jumps: Map<Long, Long>): Pair<Long, Long>? {
        val learner = LeXiaIntroMemory.Learner()
        val left = jumps.toMutableMap()
        var pos = from
        var now = 1_000L
        while (pos < until) {
            learner.feed(pos, now)?.let { return it }
            val jump = left.keys.firstOrNull { pos >= it }
            pos += if (jump != null) left.remove(jump)!! else 500
            now += 500
        }
        return null
    }

    @Test fun jumpsCloseTogetherAreOneIntro() {
        val got = watch(60_000, 300_000, mapOf(120_000L to 30_000L, 151_000L to 30_000L, 181_500L to 30_000L))!!
        assertEquals(120_000L, got.first)
        assertEquals(211_500.0, got.second.toDouble(), 1_000.0)
    }

    @Test fun oneShortStepIsNoIntro() = assertNull(watch(60_000, 200_000, mapOf(120_000L to 10_000L)))

    @Test fun longLeapIsNoIntro() = assertNull(watch(60_000, 900_000, mapOf(120_000L to 600_000L)))

    @Test fun lateInTheEpisodeIsNoIntro() = assertNull(watch(1_500_000, 1_800_000, mapOf(1_600_000L to 90_000L)))

    @Test fun playingIsNoJump() = assertNull(watch(0, 700_000, emptyMap()))

    @Test fun oneEpisodeIsEnoughUntilAnotherDisagrees() {
        assertNull(LeXiaIntroMemory.guess(emptyList(), 2))
        val a = Sample(1, 120_000, 210_000)
        assertEquals(120_000L to 210_000L, LeXiaIntroMemory.guess(listOf(a), 2))
        assertNull(LeXiaIntroMemory.guess(listOf(a, Sample(2, 300_000, 390_000)), 3))
        assertEquals(298_000L to 388_000L, LeXiaIntroMemory.guess(listOf(a, Sample(2, 300_000, 390_000), Sample(3, 298_000, 388_000)), 4))
    }

    @Test fun theEpisodeItselfIsRemembered() {
        val list = listOf(Sample(1, 120_000, 210_000), Sample(2, 300_000, 390_000))
        assertEquals(120_000L to 210_000L, LeXiaIntroMemory.guess(list, 1))
    }
}
