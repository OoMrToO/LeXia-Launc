package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** The source page's list, walked with the remote: what stands at its edges stands there whole. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SourceRowsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun settle(ms: Long) = repeat((ms / 16).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)); Thread.sleep(2) }
    private fun field(name: String) = MediaSourcePickerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
    private fun words(v: View): List<TextView> = if (v is TextView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { words(v.getChildAt(it)) } else emptyList()

    private class Page(val a: MediaSourcePickerActivity, val scroll: GlidePage, val content: ViewGroup) {
        val chosen: View get() = a.window.decorView.findFocus()
        /** Where the chosen one is on the list's window, grown as it is drawn. */
        fun chosenAt(): Rect = Rect().also {
            chosen.getDrawingRect(it)
            scroll.offsetDescendantRectToMyCoords(chosen, it)
            it.offset(0, -scroll.scrollY)
            it.inset(0, -((chosen.scaleY - 1f) * chosen.height / 2f).toInt())
        }
        /** The things the list's upper edge goes through. */
        fun cutAbove(): List<String> = (0 until content.childCount).map { content.getChildAt(it) }
            .filter { it.top < scroll.scrollY && it.bottom > scroll.scrollY }.map { "${it.top}..${it.bottom} at ${scroll.scrollY}" }
    }

    private fun page(count: Int, logo: Int = 0, test: (Page, (Int) -> Unit) -> Unit) {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val film = Pick(
            title = "Film", meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
            imdb = 7.9, year = "2026", genres = listOf("Dram"), runtime = 100, id = 1, imdbId = "tt1"
        )
        val streams = (1..count).map { MediaStream("Eklenti", "Site$it - 1080p", if (it % 2 == 0) "Türkçe dublaj" else "altyazılı", "https://example.com/$it.mp4", emptyMap(), emptyList()) }
        ActivityScenario.launch<MediaSourcePickerActivity>(Intent(app, MediaSourcePickerActivity::class.java).putExtra("media.pick", film.toJson().toString())).use { scenario ->
            settle(400)
            lateinit var p: Page
            scenario.onActivity { a ->
                // The page's own search, wherever it is, is over: only these sources.
                MediaSourcePickerActivity::class.java.getDeclaredMethod("cancelSearch").apply { isAccessible = true }.invoke(a)
                field("streams").set(a, streams)
                MediaSourcePickerActivity::class.java.getDeclaredMethod("renderStreams").apply { isAccessible = true }.invoke(a)
                // A film with its logo has a higher head: less of the list is seen.
                (field("status").get(a) as View).let { it.setPadding(0, it.paddingTop + logo, 0, it.paddingBottom) }
                p = Page(a, field("scroll").get(a) as GlidePage, field("content").get(a) as ViewGroup)
            }
            settle(600)
            test(p) { key ->
                scenario.onActivity { a ->
                    val root = a.window.decorView
                    val way = if (key == KeyEvent.KEYCODE_DPAD_DOWN) View.FOCUS_DOWN else View.FOCUS_UP
                    if (!a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))) root.findFocus()?.focusSearch(way)?.requestFocus(way)
                    a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                }
                settle(900)
            }
        }
    }

    private fun Page.whole(at: String) {
        assertEquals("$at: cut by the upper edge", emptyList<String>(), cutAbove())
        val r = chosenAt()
        assertTrue("$at: the chosen one ${r.top}..${r.bottom} in 0..${scroll.height}", r.top >= 0 && r.bottom <= scroll.height)
    }

    @Test fun nothingIsCutInHalfOnTheWayDownAndUp() {
        for (count in listOf(5, 9, 20)) for (logo in listOf(0, 60, 120)) page(count, logo) { p, press ->
            p.whole("$count sources, opening ($logo)")
            var last: View? = null
            var steps = 0
            while (p.chosen !== last && steps++ < 9) {
                last = p.chosen
                press(KeyEvent.KEYCODE_DPAD_DOWN)
                p.whole("$count sources, down $steps ($logo)")
            }
            // At the last row one more press leaves the page where it is.
            val end = p.scroll.scrollY
            press(KeyEvent.KEYCODE_DPAD_DOWN)
            assertEquals("$count sources, past the end", end, p.scroll.scrollY)
            assertTrue("a source is chosen", (p.chosen.tag as? String)?.startsWith("https://") == true)
            repeat(9) { press(KeyEvent.KEYCODE_DPAD_UP); p.whole("$count sources, up ${it + 1}") }
            assertEquals("$count sources, back at the top", 0, p.scroll.scrollY)
        }
    }

    /** The page opens on the recommended source: its white ring is seen on all four sides. */
    @Test fun theBestSourcesRimIsWhole() = page(5) { p, _ ->
        val card = p.chosen
        val at = IntArray(2).also { card.getLocationOnScreen(it) }
        val w = (card.width * card.scaleX).toInt()
        val h = (card.height * card.scaleY).toInt()
        assertTrue("the first card, marked, is chosen", words(card).any { it.text.toString() == "Önerilen" })
        val screen = onScreen(p.a.window.decorView)
        fun white(x: Int, y: Int) = screen.getPixel(x, y).let { minOf(Color.red(it), Color.green(it), Color.blue(it)) > 200 }
        val y = at[1] + h / 2
        val x = at[0] + w / 2
        assertTrue("left", (at[0] - 14..at[0] - 4).any { white(it, y) })
        assertTrue("right", (at[0] + w + 4..at[0] + w + 14).any { white(it, y) })
        assertTrue("above", (at[1] - 14..at[1] - 4).any { white(x, it) })
        assertTrue("below", (at[1] + h + 4..at[1] + h + 14).any { white(x, it) })
    }

    /** While the sources are looked for there is nothing to go to: ▼ does not push the page under its own words. */
    @Test fun theWaitingPageStaysInItsPlace() = page(0) { p, press ->
        MediaSourcePickerActivity::class.java.getDeclaredMethod("clearContent", Boolean::class.java).apply { isAccessible = true }.invoke(p.a, false)
        MediaSourcePickerActivity::class.java.getDeclaredMethod("addSkeleton").apply { isAccessible = true }.invoke(p.a)
        settle(300)
        assertTrue("it is longer than the screen", p.content.height > p.scroll.height)
        repeat(2) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals(0, p.scroll.scrollY)
    }

    /** The chosen card stays dark in its white ring: the site's name on it stays white. */
    @Test fun theChosenSourcesNameIsRead() = page(5) { p, press ->
        repeat(2) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        val name = words(p.chosen).first { it.text.startsWith("Site") }
        assertEquals(C.TEXT, name.currentTextColor)
        assertTrue("its ring", p.chosen.foreground is HomeLook.Ring)
    }
}
