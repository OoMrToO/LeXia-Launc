package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** What LeXia learns about the owner: liked genres, sound per genre, bedtime, habits. */
class TasteTest {
    private fun film(title: String, genres: List<String>, year: String = "2020", runtime: Int = 110, kind: String = "movie") = Pick(
        title = title, meta = "", overview = "", backdrop = "/$title.jpg", reason = "", trailer = "", logo = "",
        imdb = 7.0, year = year, genres = genres, runtime = runtime, poster = "/$title-p.jpg", kind = kind
    )

    private fun signals(
        liked: List<List<String>> = emptyList(), disliked: List<List<String>> = emptyList(),
        finished: List<Pick> = emptyList(), abandoned: List<Pick> = emptyList(), recent: List<String> = emptyList()
    ) = Taste.Signals(liked, disliked, finished, abandoned, recent)

    @Test
    fun likedAndFinishedGenresFitBetterThanAbandonedOnes() {
        val p = Taste.profile(signals(
            liked = listOf(listOf("Bilim Kurgu")),
            finished = listOf(film("A", listOf("Bilim Kurgu")), film("B", listOf("Gerilim"))),
            abandoned = listOf(film("C", listOf("Korku")), film("D", listOf("Korku")))
        ))
        assertEquals("Bilim Kurgu", p.genres.first())
        assertEquals("Korku", p.genres.last())
        assertTrue(p.fit(film("X", listOf("Bilim Kurgu"))) > 1.0)
        assertTrue(p.fit(film("Y", listOf("Korku"))) < 1.0)
        assertEquals(1.0, p.fit(film("Z", listOf("Western"))), 0.001)
    }

    @Test
    fun pagesLookedAtLatelyLiftTheirGenre() {
        val p = Taste.profile(signals(recent = listOf("Animasyon")))
        assertTrue(p.fit(film("X", listOf("Animasyon"))) > 1.0)
    }

    @Test
    fun soundFollowsAClearHabitOnly() {
        val anim = listOf("Animasyon")
        val drama = listOf("Dram")
        val picks = List(4) { anim to true } + List(3) { drama to false } + listOf(drama to true)
        assertEquals(true, Taste.wantsDub(picks, anim))
        assertEquals(false, Taste.wantsDub(picks, drama))
        assertNull(Taste.wantsDub(picks.take(3), anim))
        assertNull(Taste.wantsDub(List(2) { drama to true } + List(2) { drama to false }, drama))
    }

    @Test
    fun bedtimeIsTheMiddleEvening() {
        assertNull(Taste.bedtime(listOf(1400, 1410, 1420)))
        assertEquals(1420, Taste.bedtime(listOf(1380, 1500, 1420, 1410, 1440)))
    }

    @Test
    fun titleWatchedAtThisHourComesFirst() {
        val film = film("F", listOf("Dram"))
        val show = film("S", listOf("Dram"), kind = "tv")
        val thu = Calendar.THURSDAY
        val plays = List(6) { Taste.Play(show.key, true, emptyList(), thu, 22, 0L) }
        assertEquals(listOf(show, film), Taste.byHabit(listOf(film, show), plays, thu, 21))
        // Too little known: the order stays.
        assertEquals(listOf(film, show), Taste.byHabit(listOf(film, show), plays.take(3), thu, 21))
    }

    @Test
    fun outOfTheBubbleShareLearns() {
        assertEquals(0.2, Taste.exploreShare(2, 0), 0.001)
        assertEquals(0.1, Taste.exploreShare(20, 0), 0.001)
        assertEquals(0.34, Taste.exploreShare(10, 6), 0.001)
    }

    @Test
    fun outOfTheBubbleIsGoodAndNotTurnedDown() {
        val p = Taste.profile(signals(liked = listOf(listOf("Dram")), disliked = listOf(listOf("Korku"))))
        val western = film("W", listOf("Western")).let { Pick(it.title, "", "", it.backdrop, "", "", "", 8.1, "2010", it.genres, 120, it.poster) }
        val horror = Pick("H", "", "", "/H.jpg", "", "", "", 8.4, "2010", listOf("Korku"), 100, "/H-p.jpg")
        val drama = Pick("D", "", "", "/D.jpg", "", "", "", 8.6, "2010", listOf("Dram"), 100, "/D-p.jpg")
        val weak = Pick("X", "", "", "/X.jpg", "", "", "", 6.0, "2010", listOf("Western"), 100, "/X-p.jpg")
        assertEquals(listOf(western), Taste.outside(listOf(horror, drama, weak, western), p))
    }

    @Test
    fun paceNeedsThreeEveningsAndGivesTheUsualCount() {
        val day = 24 * 60 * 60 * 1000L
        val now = 100 * day
        val evenings = listOf(now - 6 * day, now - 4 * day, now - 2 * day).flatMap { listOf(it + 22 * 3600_000L, it + 23 * 3600_000L) }
        assertNull(Taste.pace(evenings.take(4), now))
        val (episodes, perWeek) = Taste.pace(evenings, now)!!
        assertEquals(2, episodes)
        assertTrue(perWeek in 3.0..7.0)
        assertTrue(Taste.finishLine(4, 2, 7.0, now).startsWith("Bu tempoyla yarın biter"))
        assertTrue(Taste.finishLine(30, 1, 3.5, now).endsWith("(akşamda 1 bölüm)"))
    }
}
