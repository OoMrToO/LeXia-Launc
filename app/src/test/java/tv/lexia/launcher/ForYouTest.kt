package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Senin için" ([ForYou]): personal picks, each with its reason, never only the popular ones. */
class ForYouTest {
    private fun t(title: String, genres: List<String> = listOf("Dram"), director: String = "", cast: List<String> = emptyList(), similar: List<Pick> = emptyList(), imdb: Double = 7.0) = Pick(
        title = title, meta = "", overview = "", backdrop = "/$title.jpg", reason = "", trailer = "", logo = "",
        imdb = imdb, year = "2020", genres = genres, runtime = 110, poster = "/$title-p.jpg",
        director = director, cast = cast.map { CastMember(it, "", "") }, similar = similar
    )

    private val empty = Taste.profile(Taste.Signals(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()))

    @Test
    fun aDirectorBehindTwoEnjoyedTitlesIsAFavourite() {
        val a = t("A", director = "Christopher Nolan", cast = listOf("Cillian Murphy"))
        val b = t("B", director = "Christopher Nolan", cast = listOf("Cillian Murphy"))
        val c = t("C", director = "Başka Biri")
        val fav = ForYou.favorites(listOf(a, b, c), emptyList())
        assertEquals("Christopher Nolan", fav.first().name)
        assertTrue(fav.first().directing)
        // One title turned down takes an actor back under the line.
        val actor = ForYou.favorites(listOf(a, b), listOf(t("D", cast = listOf("Cillian Murphy")))).filter { !it.directing }
        assertTrue(actor.none { it.name == "Cillian Murphy" })
    }

    @Test
    fun onlyTitlesWithAReasonAreOffered() {
        val near = t("Yakın")
        val loved = t("Sevilen", similar = listOf(near))
        val popular = t("Popüler", imdb = 9.0)
        val out = ForYou.rank(listOf(popular), empty, emptyList(), listOf(loved), emptyList(), emptyMap(), emptySet())
        assertEquals(listOf("Yakın"), out.map { it.pick.title })
        assertEquals("Beğendiğin bir filme benziyor: Sevilen.", out.first().long)
    }

    @Test
    fun atMostThreeLikeOneLovedTitle() {
        val genres = listOf("Dram", "Aksiyon", "Komedi", "Gerilim", "Korku", "Macera")
        val near = genres.mapIndexed { i, g -> t("Benzer$i", genres = listOf(g)) }
        val other = t("Öteki", genres = listOf("Romantik"))
        val loved = t("Sevilen", similar = near)
        val loved2 = t("Sevilen2", similar = listOf(other))
        val out = ForYou.rank(emptyList(), empty, emptyList(), listOf(loved, loved2), emptyList(), emptyMap(), emptySet())
        assertEquals(3, out.count { it.pick.title.startsWith("Benzer") })
        assertTrue(out.any { it.pick.title == "Öteki" })
    }

    @Test
    fun skippedTitlesStayOut() {
        val near = t("Yakın")
        val loved = t("Sevilen", similar = listOf(near))
        assertTrue(ForYou.rank(emptyList(), empty, emptyList(), listOf(loved), emptyList(), emptyMap(), setOf(near.key)).isEmpty())
    }

    @Test
    fun genresReadAsWords() {
        assertEquals("bilim kurgu", ForYou.said("Bilim-Kurgu"))
        assertEquals("aksiyon ve macera", ForYou.said("Aksiyon & Macera"))
    }
}
