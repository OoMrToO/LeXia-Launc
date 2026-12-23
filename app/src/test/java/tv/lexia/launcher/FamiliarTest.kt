package tv.lexia.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Nereden tanıyorum?", "Resmini seç", "Birlikte yaptıkları". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FamiliarTest {
    private val prefs = Prefs(ApplicationProvider.getApplicationContext<Context>())

    private fun pick(id: Int, title: String, director: String, vararg cast: String) = Pick.from(JSONObject(
        """{"title":"$title","id":$id,"type":"movie","backdrop":"/b$id.jpg","poster":"/p$id.jpg","director":"$director",
           "cast":[${cast.joinToString(",") { """{"name":"$it","role":"","photo":""}""" }}]}"""))

    @Test fun `each person is known from the last watched other title`() {
        val film = pick(1, "Film", "Yönetmen Bir", "Ayşe Işık", "Can Er", "Hiç Kimse")
        val watched = listOf(film, pick(2, "Son", "x", "Can Er"), pick(3, "Eski", "Yönetmen Bir", "Ayşe Işık", "Can Er"))
        assertEquals(mapOf("can er" to "Son", "ayşe ışık" to "Eski", "yönetmen bir" to "Eski"), Familiar.known(film, watched))
    }

    @Test fun `a picture chosen by hand shows everywhere and changes no key`() {
        val p = pick(77, "Film", "x")
        val key = p.key
        Looks.pick(prefs, p, "/secilen.jpg")
        assertEquals("/secilen.jpg", p.backdrop)
        assertEquals("/secilen.jpg", Pick.from(p.toJson()).backdrop)
        assertEquals("/b77.jpg", Pick.from(p.toJson()).identityBackdrop)
        assertEquals(key, Pick.from(p.toJson()).key)
        Looks.init(prefs)
        assertEquals("/secilen.jpg", p.backdrop)
        Looks.pick(prefs, p, null)
        assertEquals("/b77.jpg", p.backdrop)
        assertEquals("/b78.jpg", pick(78, "Başka", "x").backdrop)
    }

    @Test fun `an actor is looked up with the director and the lead, a director with two leads`() {
        val film = JSONObject("""{"credits":{"crew":[{"id":1,"name":"Yön","job":"Director"},{"id":9,"name":"Kur","job":"Editor"}],
            "cast":[{"id":2,"name":"İlk","order":0},{"id":3,"name":"İki","order":1},{"id":4,"name":"Üç","order":2}]}}""")
        assertEquals(listOf(1, 3), TmdbDiscover.partnersOf(film, "İlk").map { it.first })
        assertEquals(listOf(2, 3), TmdbDiscover.partnersOf(film, "Yön").map { it.first })
    }

    @Test fun `common work is by number, without the film come from`() {
        fun credits(vararg ids: Int) = JSONObject("""{"combined_credits":{"cast":[${ids.joinToString(",") {
            """{"id":$it,"media_type":"movie","title":"F$it","poster_path":"/p.jpg","popularity":$it,"genre_ids":[18]}""" }}]}}""")
        val other = TmdbDiscover.Partner("Öteki", false, credits(5, 6, 8))
        assertEquals(listOf(8), TmdbDiscover.together(credits(5, 7, 8), false, other, "movie:5").map { it.id })
    }
}
