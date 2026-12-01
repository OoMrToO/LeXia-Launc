package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Draws the film page's first screen and its rows off-device (build/shots), and checks the remote's way down. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class DetailScreensTest {

    private fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            Thread.sleep(50)
        }
    }

    @Test fun filmPage() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File("build/shots").mkdirs()
        fun other(name: String) = Pick(
            title = name, meta = "", overview = "", backdrop = "/9SSEUrSqhljBMzRe4aBTh17rUaC.jpg", reason = "", trailer = "", logo = "",
            imdb = 8.4, year = "2026", genres = listOf("Bilim Kurgu"), runtime = 156
        )
        val film = Pick(
            title = "Kurtuluş Projesi", meta = "", backdrop = "/tsRy63Mu5cu8etL1X7ZLyf7UP1M.jpg", reason = "", trailer = "aBcDeFgHiJk", logo = "",
            overview = "Hafızasını yitirmiş bir bilim insanı, uzayın derinliklerinde tek başına uyanır. Güneş'i söndürmekte olan gizemli bir tehdide karşı insanlığın son umudu olduğunu yavaş yavaş hatırlar ve beklenmedik bir dostla birlikte imkânsız bir görevin peşine düşer.",
            tagline = "İnsanlığın son umudu, yıldızların arasında.",
            imdb = 7.9, year = "2026", genres = listOf("Bilim Kurgu", "Macera", "Dram"), runtime = 156, id = 687163, imdbId = "tt12042730",
            cert = "13+", director = "Phil Lord, Christopher Miller",
            cast = listOf(CastMember("Ryan Gosling", "Ryland Grace", ""), CastMember("Sandra Hüller", "Eva Stratt", ""), CastMember("Lionel Boyce", "", "")),
            similar = listOf(other("Uzak Yıldız"), other("Yıldızlararası"), other("Marslı"))
        )
        val intent = Intent(app, DetailActivity::class.java).putExtra("film", film.toJson().toString()).putExtra("full", true)
        ActivityScenario.launch<DetailActivity>(intent).use { scenario ->
            settle(4000)
            scenario.onActivity { it.window.decorView.captureRoboImage("build/shots/film-sayfasi.png") }
            // Down from İzle: the tabs, then the cast; no step loses the remote.
            val path = ArrayList<String>()
            // Robolectric starts in touch mode: let the page's focusable views take focus as on the TV.
            scenario.onActivity { a ->
                fun walk(v: android.view.View) {
                    if (v.isFocusable) v.isFocusableInTouchMode = true
                    if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
                }
                walk(a.window.decorView)
                fun first(v: android.view.View): android.view.View? =
                    if (v is android.widget.TextView && v.text.toString() == "İzle") v
                    else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { first(g.getChildAt(it)) } }
                first(a.window.decorView)?.requestFocus()
            }
            settle(400)
            repeat(3) {
                scenario.onActivity { a ->
                    val f = a.window.decorView.findFocus()
                    path.add(f?.javaClass?.simpleName + ":" + ((f as? android.widget.TextView)?.text ?: f?.contentDescription ?: f?.tag ?: ""))
                    val next = f?.focusSearch(android.view.View.FOCUS_DOWN)
                    next?.requestFocus()
                }
                settle(600)
            }
            println("FOCUS DOWN " + path)
            scenario.onActivity { a -> check(a.window.decorView.findFocus() != null) { "Focus lost" } }
            settle(1200)
            scenario.onActivity { it.window.decorView.captureRoboImage("build/shots/film-sayfasi-satirlar.png") }
        }
    }

    /** Sinema Gecesi with one film from Listem: the same look as the film page. */
    @Test fun cinemaNight() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File("build/shots").mkdirs()
        val film = Pick(
            title = "Uzak Yıldız", meta = "", backdrop = "/9SSEUrSqhljBMzRe4aBTh17rUaC.jpg", reason = "", trailer = "", logo = "",
            overview = "Bir okul öğretmeni, uzak bir yıldız sisteminde, Dünya'yı kurtarmak için tek başına uyanır.",
            imdb = 8.4, year = "2025", genres = listOf("Bilim Kurgu", "Macera"), runtime = 156, id = 999002,
            poster = "/9SSEUrSqhljBMzRe4aBTh17rUaC.jpg", where = listOf("Netflix"), release = "2025-03-01"
        )
        Prefs(app).watchlist = listOf(film)
        ActivityScenario.launch(CinemaNightActivity::class.java).use { scenario ->
            settle(4000)
            scenario.onActivity { it.window.decorView.captureRoboImage("build/shots/sinema-gecesi.png") }
        }
    }
}
