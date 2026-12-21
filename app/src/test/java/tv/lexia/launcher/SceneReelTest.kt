package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** Kareler: each film's own scenes once, film after film. */
class SceneReelTest {
    private fun film(t: String, looks: List<String> = emptyList(), own: String = "") = Pick(
        title = t, meta = "", overview = "", backdrop = "/$t.jpg", reason = "", trailer = "", logo = "",
        imdb = 7.0, year = "2026", genres = listOf("Dram"), runtime = 100, poster = "", kind = "movie",
        ownBackdrop = own, looks = looks.map { Looks.Look(it, listOf("Dram")) }
    )

    @Test
    fun scenesComeOnceAndInFilmOrder() {
        val a = film("A", looks = listOf("/a2.jpg", "/A.jpg"), own = "/a0.jpg")
        val b = film("B")
        assertEquals(listOf("/A.jpg", "/a0.jpg", "/a2.jpg"), SceneActivity.frames(a))
        assertEquals(listOf(0 to "/A.jpg", 0 to "/a0.jpg", 0 to "/a2.jpg", 1 to "/B.jpg"), SceneActivity.reel(listOf(a, b)))
    }
}
