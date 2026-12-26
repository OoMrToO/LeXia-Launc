package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "TR Dublaj" / "TR Altyazı" on a poster, from the sources found for it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TrMarksTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun film(imdb: String, vararg countries: String) = Pick(
        title = "Deneme", meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 7.0, year = "2024", genres = emptyList(), runtime = 100, imdbId = imdb, countries = countries.toList()
    )

    private fun found(imdb: String, says: String) =
        TrMarks.note(app, imdb, listOf(MediaStream("Site", "Site 1080p", says, "https://ornek.invalid/a.mp4", emptyMap(), emptyList())))

    @Test fun aForeignFilmWithTurkishSoundIsMarked() {
        found("tt8800001", "Türkçe")
        assertEquals("TR Dublaj", TrMarks.label(app, film("tt8800001", "US")))
        found("tt8800002", "Hindi Dubbed")
        assertEquals("", TrMarks.label(app, film("tt8800002", "US")))
    }

    /** One made in Turkey has nothing to be dubbed; one made with others (its sound may be English) keeps its mark. */
    @Test fun aTurkishFilmHasNoDubMark() {
        found("tt8800003", "Türkçe")
        assertEquals("", TrMarks.label(app, film("tt8800003", "TR")))
        assertEquals("TR Dublaj", TrMarks.label(app, film("tt8800003", "AU", "TR")))
        assertEquals("TR Dublaj", TrMarks.label(app, film("tt8800003")))
    }
}
