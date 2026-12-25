package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import android.view.Gravity
import android.widget.FrameLayout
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

/** The light that crosses a film's name keeps to its letters (25 Aralık: it lit the soft shadow round them too, cut off straight at the name's edge). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class ShineTest {
    @Before fun setUp() { Fx.lite = false; ShadowChoreographer.setPaused(true); ShadowChoreographer.setFrameDelay(Duration.ofMillis(16)) }
    @After fun tearDown() { ShadowChoreographer.setPaused(false); ShadowChoreographer.setFrameDelay(Duration.ofMillis(1)) }
    private fun frames(n: Int) = repeat(n) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }

    private fun light(b: Bitmap): IntArray = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        .also { a -> for (i in a.indices) a[i] = (Color.red(a[i]) + Color.green(a[i]) + Color.blue(a[i])) / 3 }

    @Test fun theLightKeepsToTheLetters() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ui = Ui(a)
        val name = ui.text("Davet", 150, Color.rgb(170, 130, 70), 800)
        name.setShadowLayer(ui.uf(30), 0f, ui.uf(4), Color.argb(130, 0, 0, 0))
        a.setContentView(FrameLayout(a).apply { setBackgroundColor(Color.rgb(90, 90, 90)); addView(name, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)) })
        frames(5)
        val still = light(onScreen(a.window.decorView))
        // (The letters are lighter than the page, the shadow darker; a letter's own edge is a point or two of both.)
        val wide = a.window.decorView.width
        val letters = still.indices.filter { still[it] > 110 }
        val near = BooleanArray(still.size)
        for (i in letters) for (y in -2..2) for (x in -2..2) (i + y * wide + x).let { if (it in near.indices) near[it] = true }
        Fx.shine(name)
        var on = 0
        repeat(10) {
            frames(8)
            val now = light(onScreen(a.window.decorView))
            assertEquals("lit beside the letters, picture $it", 0, now.indices.count { i -> !near[i] && now[i] > still[i] + 4 })
            on = maxOf(on, letters.count { i -> now[i] > still[i] + 40 })
        }
        assertTrue("$on letter points lit", on > 500)
        frames(60)
        assertEquals("nothing is left of it", 0, light(onScreen(a.window.decorView)).let { now -> now.indices.count { i -> kotlin.math.abs(now[i] - still[i]) > 2 } })
    }
}
