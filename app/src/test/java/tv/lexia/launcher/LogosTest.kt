package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Which mark stands for a title, wherever it was found (25 Aralık): the daily list's rule (scripts/pick.py) held for its
 * own films only, and one kept in Listem before it kept the mark it came with.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LogosTest {
    private val prefs get() = Prefs(ApplicationProvider.getApplicationContext())
    @After fun tearDown() { prefs.ownLogos = emptyMap(); Logos.init(prefs) }

    private fun mark(path: String, lang: String?, votes: Double = 5.0, aspect: Double = 3.0) =
        JSONObject().put("file_path", path).put("iso_639_1", lang ?: JSONObject.NULL).put("vote_average", votes).put("aspect_ratio", aspect)
    private fun page(original: String, vararg marks: JSONObject) =
        JSONObject().put("original_language", original).put("images", JSONObject().put("logos", JSONArray(marks.toList())))
    private val asked = ArrayList<String>()

    /** [english]: the film's English name; [own]: the marks in its own language. */
    private fun find(title: String, page: JSONObject, english: String = "", own: List<JSONObject> = emptyList()): String =
        Logos.find("movie", 7, title, page) { path, params, lang ->
            asked += "$path $lang"
            if (path.endsWith("/images")) JSONObject().put("logos", JSONArray(own.filter { it.optString("iso_639_1") == params["include_image_language"] }))
            else JSONObject().put("title", english)
        }

    @Test fun theDailyListsRuleHoldsForEveryFilm() {
        // Turkish first; no picture in the wrong form.
        assertEquals("/tr.png", find("Ad", page("en", mark("/en.png", "en", 9.0), mark("/tr.png", "tr"), mark("/uzun.png", "tr", 10.0, 0.8))))
        assertEquals("/en.png", find("Ad", page("en", mark("/en.png", "en"))))
        assertEquals("", find("Ad", page("tr", mark("/en.png", "en"))))
        // Letters not read here.
        for (l in listOf("ko", "ja", "ta", "ru")) assertEquals(l, "", find("Olay", page(l, mark("/own.png", l))))
        assertEquals("/QmYp7.png", find("Ad", page("en", mark("/QmYp7.png", "en"))))
        assertTrue("nothing more to ask: $asked", asked.isEmpty())
    }

    @Test fun aForeignFilmGoesByTheNameItHasHere() {
        val squid = page("ko", mark("/squid.png", "en"))
        assertEquals("/squid.png", find("Squid Game", squid, english = "Squid Game"))
        assertEquals("", find("Kalamar Oyunu", squid, english = "Squid Game"))
        // A Spanish mark is read here: it is asked for, and only then.
        assertEquals("/casa.png", find("La Casa", page("es"), own = listOf(mark("/casa.png", "es"))))
        asked.clear()
        assertEquals("/tr.png", find("Ev", page("es", mark("/tr.png", "tr"), mark("/en.png", "en")), own = listOf(mark("/casa.png", "es"))))
        assertTrue("$asked", asked.isEmpty())
    }

    /** 31 Aralık: Harry Potter stood under "YENİ DİZİ | 25 ARALIK | HBO max", the Minions under their Azerbaijani name. */
    @Test fun aMarkThatDoesNotSayTheNameIsPassedOver() {
        val harry = "/pxyhtqspBwOcq8LxAsxaB5QNQEr.png"
        for (wrong in listOf(harry, "/zdPNBEnIFqePBJB7ndFZ5yam156.png")) {
            assertEquals("/en.png", find("Ad", page("en", mark(wrong, "tr", 9.0), mark("/en.png", "en"))))
            // In today's list, and on a title kept in Listem: the name is written.
            assertEquals("", Pick.from(JSONObject().put("id", 5).put("type", "tv").put("title", "Ad").put("logo", wrong))!!.logo)
        }
        assertEquals("/iyi.png", Pick.from(JSONObject().put("id", 5).put("type", "tv").put("title", "Ad").put("logo", "/iyi.png"))!!.logo)
    }

    /** 26 Aralık: TMDB gives any size asked for, a small file stretched; such a logo was soft wherever it stood. */
    @Test fun aSmallMarkIsNotStretched() {
        fun wide(path: String, width: Int, votes: Double) = mark(path, "en", votes).put("width", width)
        assertEquals("/big.png", find("Ad", page("en", wide("/kucuk.png", 300, 9.0), wide("/big.png", 1200, 1.0))))
        assertEquals("/iyi.png", find("Ad", page("en", wide("/iyi.png", 700, 9.0), wide("/dev.png", 3000, 1.0))))
        assertEquals(0, Logos.ownWidth("/big.png"))
        assertEquals("a small one is better than none", "/tek.png", find("Ad", page("en", wide("/tek.png", 286, 1.0))))
        assertEquals(286, Logos.ownWidth("/tek.png"))
        // Asked as it is, only where it would have been stretched.
        assertEquals("original", Img.logoSize("/tek.png", 780))
        assertEquals("w500", Img.logoSize("/tek.png", 260))
        assertEquals("w780", Img.logoSize("/big.png", 780))
        // The daily list tells it, and a title kept on this TV remembers.
        val p = Pick.from(JSONObject().put("id", 5).put("type", "movie").put("title", "Ad").put("logo", "/liste.png").put("lw", 410))
        assertEquals(410, Logos.ownWidth("/liste.png"))
        assertEquals(410, p.toJson().optInt("lw"))
        assertTrue(!kept(6, "/big.png").toJson().has("lw"))
        for (odd in listOf(0, -3, 5000)) Logos.tell("/tuhaf.png", odd)
        assertEquals(0, Logos.ownWidth("/tuhaf.png"))
    }

    private fun kept(id: Int, logo: String, title: String = "Olay") = Pick.all(JSONArray().put(JSONObject()
        .put("id", id).put("type", "movie").put("title", title).put("backdrop", "/b$id.jpg").put("poster", "/p$id.jpg").put("logo", logo))).single()

    @Test fun aMarkKeptFromBeforeIsPutRightOnce() {
        val films = listOf(kept(1, "/tamil.png"), kept(2, "/iyi.png", "Film"), kept(3, "/silinmis.png", "Film"))
        val pages = mapOf(1 to page("ta", mark("/tamil.png", "ta"), mark("/duz.png", null)), 2 to page("en", mark("/iyi.png", "en")), 3 to page("en", mark("/yeni.png", "en")))
        val asks = ArrayList<Int>()
        val ask = { path: String, _: Map<String, String>, _: String -> val id = path.substringAfter('/').substringBefore('/').toInt(); asks += id; pages[id] }
        Logos.putRight(prefs, films, ask = ask)
        assertEquals(listOf(1, 2, 3), asks)
        assertEquals("the one kept before", "/duz.png", films[0].logo)
        assertEquals("a good one stays", "/iyi.png", films[1].logo)
        assertEquals("one TMDB no longer lists stays too", "/silinmis.png", films[2].logo)
        assertEquals("written with it from now on", "/duz.png", films[0].toJson().optString("logo"))
        // Never asked again, and there at the next start.
        Logos.putRight(prefs, films, ask = ask)
        assertEquals(3, asks.size)
        Logos.init(prefs)
        assertEquals("/duz.png", kept(1, "/tamil.png").logo)
    }

    @Test fun withoutTheNetItIsTriedAgain() {
        val film = kept(4, "/kore.png")
        Logos.putRight(prefs, listOf(film)) { _, _, _ -> null }
        assertEquals("/kore.png", film.logo)
        Logos.putRight(prefs, listOf(film)) { path, _, _ -> if (path == "movie/4") page("ko", mark("/kore.png", "ko")) else null }
        assertEquals("no mark: its name is written", "", film.logo)
    }
}
