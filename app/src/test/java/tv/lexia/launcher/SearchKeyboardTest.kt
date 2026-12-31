package tv.lexia.launcher

import android.app.Application
import android.content.Context
import android.os.Looper
import android.view.inputmethod.InputMethodManager
import androidx.test.core.app.ApplicationProvider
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

    @Test fun aPageThatOpensSlowlyStillGetsItsKeyboard() {
        val page = Robolectric.buildActivity(SearchActivity::class.java).create().start().resume().visible()
        page.windowFocusChanged(false)
        idle(400)
        assertFalse("too early: Android would not open it", open)
        page.windowFocusChanged(true)
        idle(100)
        assertTrue(open)
    }

    @Test fun aQuickOneAsBefore() {
        val page = Robolectric.buildActivity(SearchActivity::class.java).setup()
        page.windowFocusChanged(true)
        idle(300)
        assertTrue(open)
    }
}
