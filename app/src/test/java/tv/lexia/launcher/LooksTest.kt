package tv.lexia.launcher

import android.app.Application
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Netflix-style artwork: the title's picture that shows the genre the owner likes most. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LooksTest {
    private val path = Regex("^/[A-Za-z0-9_-]+\\.(jpg|jpeg|png)$")

    private fun taste(vararg genres: Pair<String, Taste.Level>, scores: Map<String, Double> = emptyMap()) = Taste.Profile(
        genreScore = genres.associate { (g, l) -> g to (scores[g] ?: if (l == Taste.Level.DISLIKED) -1.0 else 1.0) },
        decades = emptyMap(), runtime = 0, levels = genres.toMap()
    )

    private val looks = listOf(Looks.Look("/action.jpg", listOf("Aksiyon")), Looks.Look("/love.jpg", listOf("Romantik")))

    @Test fun theLikedGenresPictureIsShown() {
        assertEquals("/love.jpg", Looks.choose("/own.jpg", looks, taste("Romantik" to Taste.Level.STRONG)))
        assertEquals("/action.jpg", Looks.choose("/own.jpg", looks, taste("Aksiyon" to Taste.Level.WEAK)))
    }

    @Test fun theBestLikedOfTwo() {
        val both = taste("Aksiyon" to Taste.Level.STRONG, "Romantik" to Taste.Level.STRONG, scores = mapOf("Aksiyon" to 0.4, "Romantik" to 0.9))
        assertEquals("/love.jpg", Looks.choose("/own.jpg", looks, both))
    }

    @Test fun theTitlesOwnPictureOtherwise() {
        // No profile yet, a passing liking, a disliked or an unknown genre, or nothing to choose from.
        assertEquals("/own.jpg", Looks.choose("/own.jpg", looks, null))
        assertEquals("/own.jpg", Looks.choose("/own.jpg", looks, taste("Romantik" to Taste.Level.TEMPORARY)))
        assertEquals("/own.jpg", Looks.choose("/own.jpg", looks, taste("Romantik" to Taste.Level.DISLIKED)))
        assertEquals("/own.jpg", Looks.choose("/own.jpg", looks, taste("Korku" to Taste.Level.STRONG)))
        assertEquals("/own.jpg", Looks.choose("/own.jpg", looks.take(1), taste("Aksiyon" to Taste.Level.STRONG)))
    }

    @Test fun readsOnlyRealPicturesAndKnownGenres() {
        val a = JSONArray()
            .put(JSONObject().put("b", "/a.jpg").put("g", "Aksiyon"))
            .put(JSONObject().put("b", "https://evil.example/x.jpg").put("g", "Dram"))
            .put(JSONObject().put("b", "/b.jpg").put("g", ""))
            .put("x")
            .put(JSONObject().put("b", "/c.jpg").put("g", "Bilim-Kurgu"))
        val read = Looks.read(a, "movie", path)
        assertEquals(listOf("/a.jpg", "/c.jpg"), read.map { it.path })
        assertEquals(listOf("Aksiyon"), read[0].genres)
    }

    @Test fun aListedTitleTakesItsLook() {
        val x = JSONObject().put("title", "Film").put("type", "movie").put("id", 1).put("backdrop", "/own.jpg")
            .put("genres", JSONArray().put("Aksiyon").put("Romantik"))
            .put("looks", JSONArray().put(JSONObject().put("b", "/action.jpg").put("g", "Aksiyon"))
                .put(JSONObject().put("b", "/love.jpg").put("g", "Romantik")))
        // Without a taste profile yet: the title's own picture.
        if (Taste.known() == null) assertEquals("/own.jpg", Pick.from(x).backdrop)
        // Old lists without looks read as before.
        x.remove("looks")
        assertEquals("/own.jpg", Pick.from(x).backdrop)
    }

    @Test fun keysAndSavedCopiesGoByTheTitlesOwnPicture() {
        val p = Pick(
            title = "Film", meta = "", overview = "", backdrop = "/love.jpg", reason = "", trailer = "", logo = "",
            imdb = 7.0, year = "2024", genres = listOf("Aksiyon", "Romantik"), runtime = 100, id = 7,
            ownBackdrop = "/own.jpg", looks = looks
        )
        assertEquals("/own.jpg", p.identityBackdrop)
        assertEquals("/own.jpg", TitleIds.raw(p))
        val saved = p.toJson()
        assertEquals("/own.jpg", saved.getString("backdrop"))
        assertEquals(2, saved.getJSONArray("looks").length())
        // Read back (Listem, history): the same title, its own picture as its key, the looks kept.
        val back = Pick.from(saved)
        assertEquals("/own.jpg", back.identityBackdrop)
        assertEquals(listOf("/action.jpg", "/love.jpg"), back.looks.map { it.path })
        assertEquals(listOf("Romantik"), back.looks[1].genres)
    }
}
