package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/** LeXia's own opening: the mark in the middle, then the home screen in its place, once per start and never in the way. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class OpeningTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @After fun away() { Opening.due = false; ShadowChoreographer.setFrameDelay(Duration.ofMillis(1)) }

    private fun step(ms: Long) = repeat((ms / 16).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
    private fun opening(a: MainActivity) = MainActivity::class.java.getDeclaredField("opening").apply { isAccessible = true }.get(a) as Opening?
    private fun <T> of(a: MainActivity, name: String): T = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(a).let { @Suppress("UNCHECKED_CAST") (it as T) }

    private class Shown(val a: MainActivity) { fun onActivity(f: (MainActivity) -> Unit) = f(a) }

    private fun home(due: Boolean = true, test: (Shown) -> Unit) {
        Prefs(app).run { setupDone = true; heroTrailer = false; cardTrailer = false; weather = false; saverMin = 0 }
        Opening.due = due
        val c = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).create()
        // (Frames as the TV has them; the window needs its first one before it can take the remote.)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            c.start().postCreate(null).resume().visible()
            step(64)
            c.topActivityResumed(true).windowFocusChanged(true)
            test(Shown(c.get()))
        } finally {
            c.get().finish()
            ShadowChoreographer.setPaused(false)
        }
    }

    private fun lime(a: Activity): IntRange {
        val v = a.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        val xs = (0 until b.width step 2).filter { x -> (440..600 step 4).any { y -> val c = b.getPixel(x, y); Color.green(c) > 200 && Color.blue(c) < 130 } }
        return if (xs.isEmpty()) 0..0 else xs.first()..xs.last()
    }

    @Test fun theMarkStandsInTheMiddleThenTheHomeScreenIsThere() = home { s ->
        step(700)
        s.onActivity { a ->
            assertNotNull(opening(a))
            val at = lime(a)
            assertTrue("in the middle, not in its corner: $at", at.first > 500 && at.last < 1200 && at.last - at.first > 90)
            assertEquals("nothing of the home screen yet", 0f, of<View>(a, "hero").alpha, 0f)
        }
        step(5_200)
        s.onActivity { a ->
            assertNull("it is over", opening(a))
            assertEquals(1f, of<View>(a, "hero").alpha, 0f)
            assertEquals(0f, of<View>(a, "hero").translationY, 0f)
            assertEquals(1f, of<View>(a, "stage").alpha, 0f)
            val frame = of<FrameLayout>(a, "frame")
            assertTrue((0 until frame.childCount).none { frame.getChildAt(it) is Opening })
        }
    }

    @Test fun aKeyEndsItAndDoesNothingElse() = home { s ->
        step(300)
        s.onActivity { a ->
            val before = a.currentFocus
            assertTrue(a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN)))
            assertNull(opening(a))
            assertEquals("the remote is where it was", before, a.currentFocus)
            assertEquals(1f, of<TopMenu>(a, "topMenu").brand.alpha, 0f)
            for (i in 0 until of<TopMenu>(a, "topMenu").tabs.childCount) assertEquals(1f, of<TopMenu>(a, "topMenu").tabs.getChildAt(i).alpha, 0f)
        }
    }

    @Test fun onlyWhenLeXiaStarts() = home(due = false) { s -> s.onActivity { a -> assertNull(opening(a)) } }

    @Test fun onceForAStart() = home { _ -> assertFalse(Opening.due) }
}
