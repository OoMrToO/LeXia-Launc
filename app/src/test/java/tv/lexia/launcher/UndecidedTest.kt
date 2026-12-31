package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** "Karar veremedin mi?" offers three different films: the same one from two lists counts once. */
class UndecidedTest {
    private fun film(title: String, back: String, id: Int, year: String = "2026", genre: String = "Macera") = Pick(
        title = title, meta = "", overview = "", backdrop = back, reason = "", trailer = "", logo = "",
        imdb = 8.0, year = year, genres = listOf(genre), runtime = 120, poster = "/p.jpg", id = id
    )

    @Test fun theSameFilmFromTwoListsCountsOnce() {
        val listem = film("Odyssey", "/a.jpg", 1001)
        val today = film("Odyssey", "/b.jpg", 1001)
        val noId = film("Odyssey", "/c.jpg", 0)
        val other = film("Saplantı", "/d.jpg", 1002)
        val remake = film("Odyssey", "/e.jpg", 1003, year = "1997")
        assertEquals(listOf("/a.jpg", "/d.jpg", "/e.jpg"), MainActivity.oneEach(listOf(listem, today, noId, other, remake)).map { it.backdrop })
    }

    private fun many(n: Int, from: Int = 1) = (from until from + n).map { film("Film $it", "/$it.jpg", it) }

    /** No film comes twice in the threes that follow each other, and one that is not of the usual kind says so. */
    @Test fun theNextThreeAreOthers() {
        val near = many(8)
        val far = film("Uzak", "/u.jpg", 50, genre = "Belgesel")
        val threes = OfferActivity.threes(near, listOf(far), setOf(near[1].key))
        val all = threes.flatten().map { it.film.key }
        assertEquals(all.distinct(), all)
        assertEquals(listOf(3, 3, 3), threes.map { it.size })
        assertEquals(listOf("Zevkine en yakın", "Listende bekliyor", "Alıştığından farklı"), threes[0].sortedBy { it.film.id }.map { it.why })
    }

    /** Each of the three is for another feeling: the comedy further down comes before a third adventure. */
    @Test fun eachIsForAnotherFeeling() {
        val films = many(4) + film("Gülünç", "/k.jpg", 20, genre = "Komedi") + film("Karanlık", "/g.jpg", 21, genre = "Korku")
        val three = OfferActivity.threes(films, emptyList(), emptySet())[0]
        assertEquals(listOf("Maceraya çıkmak istersen", "Gülmek istersen", "Korkmak istersen"), three.map { it.mood })
    }

    /** Too few films: nothing is offered. */
    @Test fun twoFilmsAreNoChoice() = assertEquals(0, OfferActivity.threes(many(2), emptyList(), emptySet()).size)
}
