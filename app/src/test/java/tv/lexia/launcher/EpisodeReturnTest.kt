package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Back on a series' page from the player: the episode watched last, in its season. */
class EpisodeReturnTest {
    private fun ep(season: Int, number: Int, id: String = "tt1:$season:$number") = MediaEpisode(id, "B$number", season, number)
    private val list = (1..2).flatMap { s -> (1..8).map { ep(s, it) } }

    @Test fun thePlayerWentOnToALaterEpisode() {
        assertEquals(ep(1, 5), EpisodeReturn.target("episode:tt1:1:3", "tt1:1:2", "tt1:1:5", list))
        // On into the next season: that season's episode.
        assertEquals(ep(2, 1), EpisodeReturn.target("episode:tt1:1:8", "tt1:1:7", "tt1:2:1", list))
    }

    @Test fun aRecordUnderThePlayersNameStillFindsItsCard() {
        val tmdb = list.map { it.copy(id = "tmdb:9:${it.season}:${it.episode}") }
        assertEquals(tmdb[9], EpisodeReturn.target("episode:tmdb:9:1:1", "", "tt1:2:2", tmdb))
    }

    @Test fun otherwiseThePageStaysAsItWas() {
        // Nothing new played.
        assertNull(EpisodeReturn.target("episode:tt1:1:3", "tt1:1:3", "tt1:1:3", list))
        assertNull(EpisodeReturn.target("episode:tt1:1:3", "tt1:1:3", "", list))
        // The focus was on "Devam et" or elsewhere: it stays there.
        assertNull(EpisodeReturn.target(null, "tt1:1:2", "tt1:1:5", list))
        assertNull(EpisodeReturn.target("season:1", "tt1:1:2", "tt1:1:5", list))
        // An episode the list does not have.
        assertNull(EpisodeReturn.target("episode:tt1:1:3", "tt1:1:2", "tt1:9:9", list))
    }
}
