package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.widget.FrameLayout
import android.widget.ImageView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** The coloured light under a chosen card stays whole while the card leans in (25 Aralık: a black wedge stood in it, right under the card). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class LeanGlowTest {
    @After fun tearDown() { Fx.lite = false }
    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))

    @Test fun noHoleInTheLight() {
        Fx.lite = false
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ui = Ui(a)
        val card = FrameLayout(a)
        card.background = ui.round(C.CARD, D.CARD)
        card.clipToOutline = true
        card.addView(ImageView(a).apply { setImageDrawable(ColorDrawable(Color.DKGRAY)) }, FrameLayout.LayoutParams(-1, -1))
        Fx.decorate(ui, card, D.CARD)
        HomeLook.glow(card, Color.YELLOW)
        a.setContentView(FrameLayout(a).apply {
            setBackgroundColor(Color.BLACK)
            clipChildren = false
            addView(card, FrameLayout.LayoutParams(ui.u(316), ui.u(178)).apply { leftMargin = ui.u(460); topMargin = ui.u(700) })
        })
        card.scaleX = 1.05f
        card.scaleY = 1.05f
        card.translationZ = ui.uf(30)
        settle()
        /** How light it is under the card: 60 rows of points, from just under its edge. */
        fun under(): List<IntArray> {
            card.invalidate()
            settle()
            val b = onScreen(a.window.decorView)
            val foot = (card.top + card.height * 1.03f).toInt() + ui.u(8)
            return List(ui.u(24)) { y -> IntArray(card.width - ui.u(60)) { x -> Color.red(b.getPixel(card.left + ui.u(30) + x, foot + y)) } }
        }
        val still = under()
        assertTrue("there is light: ${still[0].average()}", still[0].average() > 30)
        for ((x, y) in listOf(-7f to 0f, -4f to 0f, 3f to 0f, 7f to 0f, 0f to 6f, 0f to -6f, 0f to 2f)) {
            card.rotationY = x
            card.rotationX = y
            val now = under()
            // (The light turns with the card, so its soft end moves a little; a hole is black.)
            val holes = now.indices.sumOf { r -> now[r].indices.count { now[r][it] < still[r][it] * 0.25f } }
            assertEquals("leaning $x, $y: black points in the light", 0, holes)
        }
    }
}
