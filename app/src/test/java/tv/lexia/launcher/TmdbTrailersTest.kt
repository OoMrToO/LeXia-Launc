package tv.lexia.launcher

import android.app.Application
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 29 Aralık: the trailers of a title opened from Keşfet or the search, by the day's list's own rules. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TmdbTrailersTest {
    private fun v(key: String, lang: String?, name: String, official: Boolean = true, type: String = "Trailer") = JSONObject()
        .put("key", key).put("iso_639_1", lang ?: JSONObject.NULL).put("name", name).put("official", official).put("type", type).put("site", "YouTube").put("size", 1080)

    private fun of(own: String, vararg all: JSONObject, title: String = "Film") = TmdbTrailers.of(JSONArray(all.toList()), own, listOf(title)).map { it.key to it.label }

    @Test fun anOfficialEnglishOneDoesNotPushOutTheTurkish() {
        assertEquals(
            listOf("dub" to "Türkçe dublaj fragman", "sub" to "Türkçe altyazılı fragman", "en" to "Orijinal fragman", "tease" to "Orijinal kısa tanıtım"),
            of("en", v("tease", "en", "Teaser", type = "Teaser"), v("en", "en", "Official Trailer"), v("fan", "en", "Trailer HD", official = false),
                v("sub", "tr", "Türkçe Altyazılı Fragman", official = false), v("dub", "tr", "TÜRKÇE DUBLAJLI FRAGMAN", official = false))
        )
    }

    @Test fun anotherCountrysTrailerIsLeftOut() {
        assertEquals(emptyList<Any>(), of("tr", v("it", "en", "HIDE AND SEE! (2026) | Trailer italiano del crime drama turco")))
        assertEquals(listOf("ko" to "Orijinal fragman"), of("ko", v("de", "de", "Trailer"), v("ko", "ko", "예고편")))
        assertEquals(listOf("vf" to "Orijinal fragman"), of("fr", v("vf", "fr", "Bande-annonce officielle VF")))
        assertFalse(TmdbTrailers.otherTongue("The German Doctor | Official Trailer", "en", listOf("The German Doctor")))
        assertTrue(TmdbTrailers.otherTongue("La Casa De Gabby | Trailer español", "en", listOf("Gabby's Dollhouse")))
    }

    @Test fun itIsCalledWhatItsNameSays() {
        assertEquals("Orijinal fragman", TmdbTrailers.label("The Pitt | Season 1 Official Trailer", "tr", false))
        assertEquals("Türkçe fragman", TmdbTrailers.label("Labirent Fragman", "en", false))
        assertEquals("Türkçe fragman", TmdbTrailers.label("VAHŞİ ORMAN | FRAGMAN", "en", false))
        assertEquals("Türkçe altyazılı fragman", TmdbTrailers.label("Dune | ALTYAZILI FRAGMAN", "tr", false))
        assertEquals("Türkçe kısa tanıtım", TmdbTrailers.label("Tuzlu Kahve | Teaser", "tr", true))
    }

    @Test fun twoOfAKindAreNumberedAndTheFilmTakesThem() {
        val o = JSONObject().put("original_language", "en").put("videos", JSONObject().put("results", JSONArray()
            .put(v("AAAAAAAAAA1", "en", "Official Trailer")).put(v("AAAAAAAAAA2", null, "Final Trailer")).put(v("AAAAAAAAAA3", "tr", "Dublajlı Fragman", official = false))))
        val bare = Pick.from(JSONObject().put("type", "movie").put("id", 9).put("title", "Film").put("backdrop", "/a.jpg"))
        val p = TmdbDiscover.filled(bare, o)!!
        assertEquals("AAAAAAAAAA3", p.trailer)
        assertEquals(listOf("Türkçe dublaj fragman", "Orijinal fragman (1)", "Orijinal fragman (2)"), p.trailers.map { it.label })
    }
}
