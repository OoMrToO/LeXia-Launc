package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** "Kararsız görünüyorsun" offers three different films: the same one from two lists counts once. */
class UndecidedTest {
    private fun film(title: String, back: String, id: Int, year: String = "2026") = Pick(
        title = title, meta = "", overview = "", backdrop = back, reason = "", trailer = "", logo = "",
        imdb = 8.0, year = year, genres = listOf("Macera"), runtime = 120, poster = "/p.jpg", id = id
    )

    @Test fun theSameFilmFromTwoListsCountsOnce() {
        val listem = film("Odyssey", "/a.jpg", 1001)
        val today = film("Odyssey", "/b.jpg", 1001)
        val noId = film("Odyssey", "/c.jpg", 0)
        val other = film("Saplantı", "/d.jpg", 1002)
        val remake = film("Odyssey", "/e.jpg", 1003, year = "1997")
        assertEquals(listOf("/a.jpg", "/d.jpg", "/e.jpg"), MainActivity.oneEach(listOf(listem, today, noId, other, remake)).map { it.backdrop })
    }
}
