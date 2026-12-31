package tv.lexia.launcher

import android.app.Application
import android.content.Context
import android.os.Looper
import android.view.inputmethod.InputMethodManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** 31 Aralık: the search page's keyboard is asked for once the page has the remote; before that Android does not open it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SearchKeyboardTest {
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private val open get() = shadowOf(ApplicationProvider.getApplicationContext<Context>().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).isSoftInputVisible

    private fun views(v: android.view.View): List<android.view.View> = listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun page() = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false).let { Robolectric.buildActivity(SearchActivity::class.java).setup().also { it.windowFocusChanged(true); idle(500) }.get() }
    private fun key(a: SearchActivity, name: String) = views(a.window.decorView).first { it.isClickable && (it.contentDescription == name || (it as? android.widget.TextView)?.text?.toString() == name) }
    private fun box(a: SearchActivity) = views(a.window.decorView).filterIsInstance<android.widget.EditText>().single()

    /** The page has letters of its own (31 Aralık): the TV's keyboard does not come over it by itself. */
    @Test fun theLettersWriteAndTheTvsKeyboardStaysAway() {
        val a = page()
        val at = a.currentFocus
        assertTrue("the remote is on the first letter: $at ${at?.contentDescription}", key(a, "A").isFocused)
        for (k in listOf("D", "İ", "Z", "İ", "Boşluk", "I", "Ş", "Sil")) key(a, k).performClick()
        assertEquals("dizi ı", box(a).text.toString())
        key(a, "Sil").performLongClick()
        assertEquals("", box(a).text.toString())
        assertFalse(open)
    }

    @Test fun itsLastKeyBringsTheTvsOwn() {
        val a = page()
        key(a, "Klavye").performClick()
        idle(500)
        assertTrue(open)
    }

    @Test fun soDoesOkOnTheBox() {
        val a = page()
        box(a).requestFocus()
        idle(300)
        assertFalse("passing over it", open)
        a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
        idle(500)
        assertTrue(open)
    }
}
