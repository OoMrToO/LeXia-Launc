package tv.lexia.launcher

import android.app.Application
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** 29 Aralık ("Tıkladım, beni attı YouTube'un kendi uygulamasına"): "Yeni fragman çıktı: Arıcı 2" from the bell. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NewTrailerNoticeTest {
    @Before @After fun clean() {
        DailyTrailers.clearForTests()
        AppleTrailers.clearForTests()
        ChannelTrailers.clearForTests()
    }

    private fun film() = Pick.from(JSONObject().put("title", "Arıcı 2").put("id", 1440769).put("type", "movie").put("year", "2027")
        .put("trailer", "5HK3wimDxBI").put("trailers", JSONArray().put(JSONObject().put("k", "5HK3wimDxBI").put("n", "Orijinal fragman")))
        .put("dm", JSONArray().put(JSONObject().put("k", "xboa4b6").put("n", DailyTrailers.SUB))))

    @Test fun oneThatDoesNotPlayGivesWayToTheFilmsOwn() {
        val p = TrailerWatch.film(film(), "yeniVideo01", "Resmi Altyazılı Fragman")
        // The trailer's page knows the film by the trailer it opened with.
        assertEquals(DailyTrailers.SUB, p.trailers.first { it.key == "yeniVideo01" }.label.substringBefore(" ("))
        val next = StreailerTrailers.choose(p, null, setOf("yeniVideo01"))
        assertTrue(next, OwnTrailers.mine(next))
        // The rest of them stay behind it.
        assertTrue(p.trailers.any { it.key == "5HK3wimDxBI" })
    }

    @Test fun aKnownOneKeepsItsNameAndIsThereOnce() {
        val p = TrailerWatch.film(film(), "5HK3wimDxBI", "Official Trailer")
        assertEquals(listOf("Orijinal fragman"), p.trailers.filter { it.key == "5HK3wimDxBI" }.map { it.label })
        assertEquals("Yeni fragman", TrailerWatch.film(film(), "yeniVideo01", "Final Trailer").trailers.first { it.key == "yeniVideo01" }.label)
    }

    @Test fun theBellTellsTheTrailersPageWhichFilmItIs() {
        val main = File("src/main/java/tv/lexia/launcher/MainActivity.kt").readText()
        assertEquals(emptyList<String>(), Regex("TrailerActivity\\.open\\(this, \\w+\\.video.*").findAll(main).map { it.value }.toList())
    }

    @Test fun theYouTubeAppOpensOnlyWhenItWasChosen() {
        val page = File("src/main/java/tv/lexia/launcher/TrailerActivity.kt").readText()
        // In `open`, under the setting; the page itself never leaves for it.
        assertEquals(listOf("youtube(a, id)"), Regex("(?<!fun )\\byoutube\\([^)]*\\)").findAll(page).map { it.value }.toList())
    }
}
