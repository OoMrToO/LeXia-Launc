package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import android.view.KeyEvent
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
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/** Ayarlar: the white plate on its way from row to row. What it passes over can always be read. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SettingsPlateTest {
    private lateinit var a: SettingsActivity

    @Before fun open() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        val c = Robolectric.buildActivity(SettingsActivity::class.java).create()
        a = c.get()
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        c.start().postCreate(null).resume().visible()
        frames(4)
        c.topActivityResumed(true).windowFocusChanged(true)
        frames(60)
        // The first page is a board of cards (31 Aralık): the plate is on the pages behind them.
        rows.first { it.tag.get("title") == "Oynatma" }.performClick()
        frames(60)
    }

    @After fun back() {
        ShadowChoreographer.setPaused(false)
        a.finish()
        Net.onlyHosts = null
        PlayerStores.forget()
    }

    private fun frames(n: Int, each: () -> Unit = {}) = repeat(n) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)); each() }
    private fun Any.get(name: String): Any? = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)
    @Suppress("UNCHECKED_CAST")
    private val rows get() = (a.get("rows") as List<View>).filter { it.tag != null }
    private val plate get() = a.get("plate") as View
    private fun texts(v: View): List<TextView> = when (v) { is TextView -> listOf(v); is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }; else -> emptyList() }
    private fun title(row: View) = texts(row).first { it.text.toString() == row.tag.get("title") }
    private fun top(v: View): Float { var y = 0f; var p: View? = v; while (p != null && p !== a.window.decorView) { y += p.y - ((p.parent as? View)?.scrollY ?: 0); p = p.parent as? View }; return y }
    private fun press(code: Int) {
        val f = a.window.decorView.findFocus()
        if (!f.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))) f.focusSearch(if (code == KeyEvent.KEYCODE_DPAD_DOWN) View.FOCUS_DOWN else View.FOCUS_UP)?.requestFocus()
        f.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    /** What cannot be read now: light words under the plate, dark ones beside it. */
    private fun unread(): List<String> {
        if (plate.alpha < 0.95f) return emptyList()
        val from = top(plate)
        val to = from + plate.height
        return rows.flatMap { row ->
            texts(row).filter { it.isShown && it.alpha > 0.3f && it.text.isNotBlank() && it.background == null }.mapNotNull {
                val mid = top(it) + it.height / 2f
                // Where the plate's edge cuts through the words both are half read.
                if (mid > from - it.height / 2f && mid < from + it.height / 2f || mid > to - it.height / 2f && mid < to + it.height / 2f) return@mapNotNull null
                val dark = android.graphics.Color.red(it.currentTextColor) < 90
                if (dark == (mid in from..to)) null else "${it.text}: ${if (dark) "dark on dark" else "white on white"}"
            }
        }
    }

    @Test fun whatThePlatePassesOverCanBeRead() {
        val seen = ArrayList<String>()
        for (k in listOf(20, 20, 20, 19, 19, 20)) {
            val was = a.window.decorView.findFocus()
            press(k)
            assertTrue(a.window.decorView.findFocus() !== was)
            var n = 0
            frames(30) { n++; unread().forEach { seen += "$k +${n * 16} ms $it" } }
        }
        assertEquals(emptyList<String>(), seen)
    }

    /** The key held down: the plate may be behind, the words never. */
    @Test fun withTheKeyHeldToo() {
        val seen = ArrayList<String>()
        for (k in List(7) { 20 } + List(7) { 19 }) { press(k); frames(4) { seen += unread() } }
        frames(30)
        assertEquals(emptyList<String>(), seen)
        val row = a.window.decorView.findFocus()
        assertEquals(top(row), top(plate), 1f)
        assertEquals(row.height.toFloat(), plate.height.toFloat(), 1f)
        assertEquals(C.INK, title(row).currentTextColor)
        assertEquals(1, rows.count { title(it).currentTextColor == C.INK })
    }
}
