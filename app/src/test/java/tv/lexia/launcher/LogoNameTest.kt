package tv.lexia.launcher

import android.app.Activity
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** A film's logo or its name, never one and then the other in a blink. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LogoNameTest {
    private lateinit var title: TextView
    private lateinit var logo: ImageView

    @Before fun open() {
        Fx.lite = true
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        title = TextView(a)
        logo = ImageView(a)
        a.setContentView(FrameLayout(a).apply { addView(title); addView(logo) })
        shadowOf(Looper.getMainLooper()).idle()
    }

    @After fun close() { Fx.lite = false }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun shows(name: Int, picture: Int) {
        assertEquals(name, title.visibility)
        assertEquals(picture, logo.visibility)
    }

    @Test fun `the name is not written while the logo is on its way`() {
        LogoName.wait(title, logo)
        pass(300)
        shows(View.INVISIBLE, View.GONE)
        LogoName.came(title, logo)
        pass(2_000)
        shows(View.GONE, View.VISIBLE)
    }

    @Test fun `a late logo leaves the name until it comes`() {
        LogoName.wait(title, logo)
        pass(LogoName.WAIT_MS + 50)
        shows(View.VISIBLE, View.GONE)
        LogoName.came(title, logo)
        shows(View.GONE, View.VISIBLE)
    }

    @Test fun `the next film's wait is its own`() {
        LogoName.wait(title, logo)
        pass(500)
        LogoName.wait(title, logo)
        pass(300)
        shows(View.INVISIBLE, View.GONE)
        LogoName.name(title, logo)
        shows(View.VISIBLE, View.GONE)
    }
}
