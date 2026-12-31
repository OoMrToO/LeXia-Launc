package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** Arama before the film list is in: its words have room, and nothing is said twice (25 Aralık: a hint and "TÜRLER" stood one on the other). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SearchEmptyTest {
    private var was: List<Pick> = emptyList()

    @Before fun setUp() {
        was = SearchActivity.pool
        SearchActivity.pool = emptyList()
        Net.onlyHosts = listOf("http://127.0.0.1:9")
    }

    @After fun tearDown() {
        SearchActivity.pool = was
        Net.onlyHosts = null
    }

    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())

    @Test fun theWordsHaveRoom() {
        val a = Robolectric.buildActivity(SearchActivity::class.java).setup().get()
        repeat(30) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
        val words = views(a.window.decorView).filterIsInstance<TextView>().filter { it.isShown && it.text.isNotEmpty() && it.height > 0 }
        val label = words.single { it.text.toString().startsWith("Türler") }
        val at = IntArray(2)
        fun top(v: View): Int { v.getLocationInWindow(at); return at[1] }
        val box = views(a.window.decorView).filterIsInstance<android.widget.EditText>().single().parent as View
        val above = (words.filter { it !is android.widget.EditText && it.left >= 0 && IntArray(2).also(it::getLocationInWindow)[0] > 600 && top(it) < top(label) && top(it) > top(box) + box.height / 2 }.map { top(it) + it.height } + (top(box) + box.height)).max()
        assertTrue("${top(label) - above} points over Türler", top(label) - above >= Ui(a).u(24))
        assertEquals("the box says it already", 0, words.count { it !is android.widget.EditText && "oyuncu" in it.text })
    }

    /** 31 Aralık: "Son aramalarımı temizle" was a last chip at the foot of the screen, and was not found. */
    @Test fun clearingTheSearchesIsInSight() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        Prefs(app).searches = listOf("Yüzüklerin Efendisi", "Karayip Korsanları", "Eşref Tek", "Harry Potter", "Interstellar", "Taşacak Bu Deniz", "Dune", "Leyla").joinToString("\n")
        val a = Robolectric.buildActivity(SearchActivity::class.java).setup().get()
        repeat(30) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
        fun shown() = views(a.window.decorView).filterIsInstance<TextView>().filter { it.isShown }
        val clear = shown().single { it.text.toString() == "Temizle" }
        fun top(v: View) = IntArray(2).also(v::getLocationInWindow)[1]
        val first = shown().single { it.text.toString() == "Yüzüklerin Efendisi" }
        assertTrue("over the searches", top(clear) + clear.height <= top(first))
        val last = shown().filter { it.isFocusable && it.text.toString() in Prefs(app).searches }.maxOf { top(it) + it.height }
        assertTrue("the last search is on the screen: $last", last <= a.window.decorView.height)
        assertTrue(clear.isFocusable)
        clear.performClick()
        assertEquals("", Prefs(app).searches)
        assertTrue(shown().none { it.text.toString() == "Temizle" || it.text.toString() == "Dune" })
        assertEquals("the remote is on the letters", "A", (a.window.decorView.findFocus() as? TextView)?.text?.toString())
    }
}
