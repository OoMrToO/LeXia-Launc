package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.media3.common.text.Cue
import androidx.media3.ui.SubtitleView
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
import org.robolectric.shadows.ShadowChoreographer
import java.io.File
import java.time.Duration

/**
 * kullanıcı, 26 Aralık: "gömdüğümüz altyazıyı güzelleştireceğiz": a trailer's lines are read over any picture, they fit
 * the cinema band with both their rows, and come and go softly.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class TrailerCaptionsTest {
    private val page = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val ui = Ui(page)
    private val frame = FrameLayout(page).also(page::setContentView)
    private val view = SubtitleView(page).also { TrailerCaptions.style(it, ui); frame.addView(it, FrameLayout.LayoutParams(-1, -1)) }

    @After fun back() { Fx.lite = false; beat(false) }

    private fun cue(t: String) = listOf(Cue.Builder().setText(t).build())
    private fun pass(ms: Long) = repeat((ms / 10).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)) }
    private val written: Int get() = SubtitleView::class.java.getDeclaredField("cues").apply { isAccessible = true }.let { (it.get(view) as List<*>).size }
    private val alpha: Float get() = view.getChildAt(0).alpha

    /** The screen with [ground] behind the lines. */
    private fun shot(ground: Int, foot: Float): Bitmap {
        frame.setBackgroundColor(ground)
        frame.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        frame.layout(0, 0, 1920, 1080)
        TrailerCaptions.place(view, foot, 0f)
        view.getChildAt(0).alpha = 1f
        return Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { b ->
            frame.draw(Canvas(b))
            System.getenv("LEXIA_SHOTS")?.let { d -> File(d, "altyazi_${Integer.toHexString(ground)}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
    }

    private fun rows(b: Bitmap, seen: (Int) -> Boolean) = (0 until b.height).filter { y -> (0 until b.width).any { seen(b.getPixel(it, y)) } }

    @Test fun theyAreReadOverSnowAsOverANight() {
        TrailerCaptions.show(view, cue("Ne yaparsan yap,\nsakın arkana bakma."), ui)
        val snow = shot(Color.WHITE, 60f)
        // Every letter has its dark edge: along a row through the letters it is met again and again.
        val row = (0 until 1080).maxOf { y -> (1 until 1920).count { x -> Color.red(snow.getPixel(x, y)) < 90 && Color.red(snow.getPixel(x - 1, y)) >= 90 } }
        assertTrue("$row dark strokes in a row", row > 20)
        // And the shadow is soft: greys between the two, wider than the edge.
        assertTrue(rows(snow) { Color.red(it) in 120..235 }.size > 100)
        assertEquals("white itself", 255, (0 until 1920).maxOf { x -> (900 until 1000).maxOf { Color.red(shotNight.getPixel(x, it)) } })
    }
    private val shotNight by lazy { shot(Color.BLACK, 60f) }

    /** The upper row stood over the band's edge ("İ", "Ğ"). */
    @Test fun bothRowsStandInTheCinemaBand() {
        TrailerCaptions.show(view, cue("ÇĞİŞ Ne yaparsan yap,\nsakın gözünü ayırma, jöq."), ui)
        val seen = rows(shot(Color.BLACK, ui.uf(HeroCinema.FOOT))) { Color.red(it) > 200 }
        assertTrue("from ${seen.first()} to ${seen.last()}", seen.first() >= 1080 - HeroCinema.BAND && seen.last() < 1080 - 20)
        assertTrue("two rows of them", seen.last() - seen.first() > 80)
    }

    /** The screen's own beat, not Robolectric's (which has a move over at once). */
    private fun beat(on: Boolean) {
        ShadowChoreographer.setPaused(on)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(if (on) 16 else 1))
    }

    @Test fun theyComeAndGoSoftly() {
        beat(true)
        TrailerCaptions.show(view, cue("Kim o?"), ui)
        assertTrue("up from nothing", alpha < 0.2f)
        pass(400)
        assertEquals(1f, alpha)
        // The next one at once, in its place.
        TrailerCaptions.show(view, cue("Benim."), ui)
        assertEquals(1f, alpha)
        TrailerCaptions.show(view, emptyList(), ui)
        assertEquals("still there on its way out", 1, written)
        pass(90)
        assertTrue("$alpha", alpha in 0.05f..0.95f)
        TrailerCaptions.show(view, emptyList(), ui)
        pass(300)
        assertEquals(0, written)
        assertEquals(1f, alpha)
        // A new one while the last is going: it does not go with it.
        TrailerCaptions.show(view, cue("Son."), ui)
        pass(400)
        TrailerCaptions.show(view, emptyList(), ui)
        pass(60)
        TrailerCaptions.show(view, cue("Değil."), ui)
        pass(600)
        assertEquals(1, written)
        assertEquals(1f, alpha)
    }

    @Test fun onAWeakTvNothingMoves() {
        Fx.lite = true
        TrailerCaptions.show(view, cue("Kim o?"), ui)
        assertEquals(1f, alpha)
        TrailerCaptions.show(view, emptyList(), ui)
        assertEquals(0, written)
    }
}
