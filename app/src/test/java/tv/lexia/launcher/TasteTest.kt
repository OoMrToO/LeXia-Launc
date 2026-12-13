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
        finished: List<Pick> = emptyList(), abandoned: List<Pick> = emptyList(), recent: List<String> = emptyList(),
        recentPlays: List<String> = emptyList()
    ) = Taste.Signals(liked, disliked, finished, abandoned, recent, recentPlays = recentPlays)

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
    fun topicsOfFinishedTitlesLiftOnlyAfterTwo() {
        val tags = mapOf("A" to listOf("k:soygun"), "B" to listOf("k:soygun", "m:gerilimli"), "C" to listOf("k:zombi"), "D" to listOf("k:zombi"))
        val of: (Pick) -> List<String> = { tags[it.title].orEmpty() }
        val p = Taste.profile(Taste.Signals(emptyList(), emptyList(),
            listOf(film("A", listOf("Dram")), film("B", listOf("Dram"))),
            listOf(film("C", listOf("Dram")), film("D", listOf("Dram"))), emptyList(), tagsOf = of))
        val heist = film("H", listOf("Western"))
        val plain = film("P", listOf("Western"))
        val zombie = film("Z", listOf("Western"))
        val more: (Pick) -> List<String> = { when (it.title) { "H" -> listOf("k:soygun"); "Z" -> listOf("k:zombi"); else -> of(it) } }
        val q = Taste.profile(Taste.Signals(emptyList(), emptyList(),
            listOf(film("A", listOf("Dram")), film("B", listOf("Dram"))),
            listOf(film("C", listOf("Dram")), film("D", listOf("Dram"))), emptyList(), tagsOf = more))
        assertTrue(q.fit(heist) > q.fit(plain))
        assertTrue(q.fit(zombie) < q.fit(plain))
        assertEquals("k:soygun", q.likedTag(heist))
        // "gerilimli" was in one finished film only: not a taste yet.
        assertNull(p.likedTag(film("B", listOf("Dram"))).takeIf { it == "m:gerilimli" })
        assertEquals(1.0, Taste.profile(signals()).fit(heist), 0.001)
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

    @Test
    fun oneFilmIsNotATaste() {
        val p = Taste.profile(signals(finished = listOf(film("A", listOf("Western")))))
        assertEquals(Taste.Level.UNKNOWN, p.level("Western"))
        val three = Taste.profile(signals(finished = listOf("A", "B", "C").map { film(it, listOf("Western")) }))
        assertEquals(Taste.Level.STRONG, three.level("Western"))
        assertEquals(Taste.Level.WEAK, Taste.profile(signals(finished = listOf("A", "B").map { film(it, listOf("Western")) })).level("Western"))
    }

    @Test
    fun leavingOneFilmEarlyIsNotADislike() {
        val once = Taste.profile(signals(abandoned = listOf(film("A", listOf("Korku")))))
        assertEquals(Taste.Level.UNKNOWN, once.level("Korku"))
        assertTrue(once.disliked.isEmpty())
        val twice = Taste.profile(signals(abandoned = listOf(film("A", listOf("Korku")), film("B", listOf("Korku")))))
        assertEquals(Taste.Level.DISLIKED, twice.level("Korku"))
    }

    @Test
    fun theLastDaysAreATemporaryInterest() {
        val p = Taste.profile(signals(recent = listOf("Animasyon"), recentPlays = listOf("Animasyon", "Animasyon")))
        assertEquals(Taste.Level.TEMPORARY, p.level("Animasyon"))
        assertTrue(p.liked.contains("Animasyon"))
        // A long habit weighs more than the last days.
        val q = Taste.profile(signals(finished = listOf("A", "B", "C").map { film(it, listOf("Dram")) }, recent = listOf("Animasyon")))
        assertTrue(q.score("Dram") > q.score("Animasyon"))
    }

    @Test
    fun theOwnersWordWins() {
        val learned = signals(finished = listOf("A", "B", "C").map { film(it, listOf("Korku")) })
        val fixed = Taste.profile(Taste.Signals(learned.liked, learned.disliked, learned.finished, learned.abandoned, learned.recentGenres,
            fixes = mapOf("Korku" to Taste.FIX_HATE, "Dram" to Taste.FIX_LOVE, "Western" to Taste.FIX_NEUTRAL)))
        assertEquals(Taste.Level.DISLIKED, fixed.level("Korku"))
        assertEquals(Taste.Level.STRONG, fixed.level("Dram"))
        assertTrue(fixed.fit(film("X", listOf("Korku"))) < 1.0)
        assertEquals(1.0, fixed.fit(film("Y", listOf("Western"))), 0.001)
    }

    @Test
    fun oldFilmsCountLess() {
        val day = 24 * 60 * 60 * 1000L
        val now = 1000 * day
        assertEquals(1.0, Taste.decay(now - 30 * day, now), 0.001)
        assertEquals(0.5, Taste.decay(now - 240 * day, now), 0.01)
        assertEquals(0.35, Taste.decay(now - 900 * day, now), 0.001)
    }

    @Test
    fun offeredAgainAndAgainWeighsLess() {
        val day = 24 * 60 * 60 * 1000L
        val now = 100 * day
        assertEquals(1.0, Taste.fatigue(0, 0L, now), 0.001)
        assertTrue(Taste.fatigue(3, now - day, now) < Taste.fatigue(1, now - day, now))
        assertEquals(0.35, Taste.fatigue(10, now - day, now), 0.001)
        assertEquals(1.0, Taste.fatigue(5, now - 30 * day, now), 0.001)
    }

    @Test
    fun unansweredNudgesWaitLonger() {
        val h = 60 * 60 * 1000L
        assertEquals(6 * h, Taste.nudgeGap(6 * h, 0))
        assertEquals(6 * h, Taste.nudgeGap(6 * h, 1))
        assertEquals(12 * h, Taste.nudgeGap(6 * h, 2))
        assertEquals(7 * 24 * h, Taste.nudgeGap(6 * h, 9))
    }

    @Test
    fun risingGenresNeedAClearChange() {
        val day = 24 * 60 * 60 * 1000L
        val now = 400 * day
        val before = List(12) { Taste.Play("d$it", false, listOf("Dram"), 2, 21, now - (60 + it) * day) }
        val lately = List(4) { Taste.Play("k$it", false, listOf("Komedi"), 2, 21, now - it * day) }
        assertEquals(listOf("Komedi"), Taste.rising(before + lately, now))
        assertTrue(Taste.rising(lately, now).isEmpty())
    }

    @Test
    fun homeRowsOrderOnlyByClearUse() {
        assertNull(Taste.rowUse(List(19) { "top" }))
        val use = Taste.rowUse(List(12) { "cinema" } + List(8) { "top" })!!
        assertEquals(listOf("cinema", "top", "list", "soon"), Taste.byUse(listOf("top", "list", "cinema", "soon"), use, emptySet()))
        assertEquals(listOf("top", "list", "cinema"), Taste.byUse(listOf("top", "list", "cinema"), use, setOf("cinema")))
    }

    @Test
    fun aGenreNewThisMonthIsADiscovery() {
        val day = 24 * 60 * 60 * 1000L
        val now = 400 * day
        val before = List(10) { Taste.Play("d$it", false, listOf("Dram"), 2, 21, now - (60 + it) * day) }
        val lately = listOf(Taste.Play("w", false, listOf("Vahşi Batı", "Dram"), 2, 21, now - day))
        assertEquals(listOf("Vahşi Batı"), Taste.discovered(before + lately, now))
        assertTrue(Taste.discovered(lately, now).isEmpty())
    }
}
