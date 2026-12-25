package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** A page left alone lets the screen go after a while, and holds it again once somebody is there ([PageSaver]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class QuietScreenTest {
    private fun pass(min: Int) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(min.toLong()))

    @After fun back() { Net.onlyHosts = null }

    @Test fun aPageLeftAloneLetsTheScreenGoAndTakesItBack() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        PageSaver.films = emptyList()
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val p = Prefs(a)
        p.saverMin = 5
        p.saverHoldMin = 30
        fun held() = a.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0
        fun key() = a.window.callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
        PageSaver.resumed(a)
        assertTrue(held())
        // Somebody comes just before it is let go: the time starts again.
        pass(34)
        key()
        pass(3)
        assertTrue(held())
        pass(33)
        assertFalse(held())
        key()
        assertTrue(held())
        PageSaver.paused(a)
        a.finish()
    }
}
