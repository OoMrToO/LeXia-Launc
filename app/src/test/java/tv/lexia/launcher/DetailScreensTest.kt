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
        // Its quiet trailer comes from the internet, sometimes in time for the drawing: Robolectric cannot draw a video surface.
        Prefs(app).heroTrailer = false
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

    /**
     * The buttons of a film opened from a row: ▶ on İzle goes to Fragman (it went to the row's next film), then to
     * Listeme ekle; past the end of either row of buttons the row's next film comes, ◀ on İzle the one before.
     */
    @Test fun theButtonsSideKeys() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        fun film(name: String, id: Int) = Pick(
            title = name, meta = "", overview = "Bir hikâye.", backdrop = "/b$id.jpg", reason = "", trailer = "aBcDeFgHiJk", logo = "",
            imdb = 8.3, year = "2026", genres = listOf("Macera"), runtime = 173, id = id, tagline = "Tanrılara meydan oku."
        )
        val row = listOf(film("Önceki", 1), film("Odyssey", 2), film("Sonraki", 3))
        // The row it was opened from (as Keşfet does); the start itself is not needed here.
        try { DetailActivity.open(app, row[1], row = row) } catch (e: Exception) { }
        fun views(v: android.view.View): List<android.view.View> =
            listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
        fun button(a: DetailActivity, label: String): android.view.View = views(a.window.decorView).filter { v ->
            v.isFocusable && v.isShown && (if (v is android.widget.TextView) v.text.toString() == label
                else views(v).any { it is android.widget.TextView && it.text.toString() == label })
        }.minBy { views(it).size }
        // As the TV's window does: the page sees the key first; unused, the focus moves that way.
        fun press(a: DetailActivity, key: Int) {
            val used = a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key))
            a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key))
            val dir = if (key == android.view.KeyEvent.KEYCODE_DPAD_LEFT) android.view.View.FOCUS_LEFT else android.view.View.FOCUS_RIGHT
            if (!used && !a.isFinishing) a.window.decorView.findFocus()?.focusSearch(dir)?.requestFocus()
        }
        fun launch(check: (DetailActivity) -> Unit) {
            val intent = Intent(app, DetailActivity::class.java).putExtra("film", row[1].toJson().toString())
            ActivityScenario.launch<DetailActivity>(intent).use { scenario ->
                settle(3000)
                scenario.onActivity { a ->
                    views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
                    check(a)
                }
            }
        }
        val right = android.view.KeyEvent.KEYCODE_DPAD_RIGHT
        val left = android.view.KeyEvent.KEYCODE_DPAD_LEFT
        launch { a ->
            button(a, "İzle").requestFocus()
            press(a, right)
            check(!a.isFinishing) { "▶ on İzle left for the row's next film" }
            check(a.window.decorView.findFocus() === button(a, "Fragman")) { "▶ on İzle went to ${(a.window.decorView.findFocus() as? android.widget.TextView)?.text}, next ${a.window.decorView.findFocus()?.focusSearch(android.view.View.FOCUS_RIGHT)}, asked ${button(a, "Fragman")}" }
            press(a, right)
            check(!a.isFinishing && a.window.decorView.findFocus() === button(a, "Listeme ekle")) { "▶ on Fragman went to ${a.window.decorView.findFocus()}" }
            press(a, right)
            check(a.isFinishing) { "▶ on Listeme ekle did not turn the row" }
        }
        launch { a ->
            button(a, "Beğendim").requestFocus()
            for (name in listOf("Beğendim", "İzledim", "Bu akşam izle", "Bana önerme", "Resmini değiştir")) {
                check(!a.isFinishing && a.window.decorView.findFocus() === button(a, name)) { "$name: ▶ went to ${a.window.decorView.findFocus()}" }
                press(a, right)
            }
            // Past the last button: the row's next film, as before.
            check(a.isFinishing) { "▶ on the last button did not turn the row" }
        }
        launch { a ->
            button(a, "İzle").requestFocus()
            press(a, left)
            check(a.isFinishing) { "◀ on İzle did not turn the row" }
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
