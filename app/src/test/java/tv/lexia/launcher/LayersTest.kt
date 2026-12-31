package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 31 Aralık ("Çok kasıyor"): what nobody can see behind a page's picture is not painted, and the page looks the very same. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class LayersTest {
    private val page = Robolectric.buildActivity(Activity::class.java).setup().get()

    private fun picture(c: Int, seeThrough: Boolean = false) = ImageView(page).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        val b = Bitmap.createBitmap(40, 22, Bitmap.Config.ARGB_8888)
        b.eraseColor(c)
        b.setHasAlpha(seeThrough)
        setImageDrawable(BitmapDrawable(resources, b))
    }

    private fun lay(f: FrameLayout) = f.also {
        page.setContentView(it)
        it.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY))
        it.layout(0, 0, W, H)
    }

    private fun look(v: View): IntArray {
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        return IntArray(W * H).also { b.getPixels(it, 0, W, 0, 0, W, H) }
    }

    /** The two of them look the same with [change] made to the picture in front; answers what was painted. */
    private fun same(front: () -> ImageView = { picture(Color.RED) }, change: (ImageView) -> Unit): List<Int> {
        fun fill(f: FrameLayout) = lay(f.apply {
            addView(View(page).apply { setBackgroundColor(Color.BLUE) })
            addView(picture(Color.GREEN))
            addView(front().also(change))
            addView(picture(Color.WHITE).apply { alpha = 0.25f })
        })
        val plain = look(fill(FrameLayout(page).apply { setBackgroundColor(Color.BLACK) }))
        val layers = fill(Layers(page, Color.BLACK)) as Layers
        assertTrue(plain.contentEquals(look(layers)))
        return layers.painted()
    }

    @Test fun onlyWhatIsSeenIsPainted() = assertEquals(listOf(2, 3), same { })

    @Test fun aPictureComingInLetsTheOneUnderItThrough() = assertEquals(listOf(1, 2, 3), same { it.alpha = 0.6f })

    @Test fun oneThatDoesNotCoverHidesNothing() {
        val under = listOf(1, 2, 3)
        assertEquals(under, same { it.visibility = View.INVISIBLE })
        assertEquals(under, same { it.scaleX = 0.9f })
        assertEquals(under, same { it.translationX = 12f })
        assertEquals(under, same { it.rotation = 2f; it.scaleX = 1.01f; it.scaleY = 1.01f })
        assertEquals(under, same { it.setPadding(4, 0, 0, 0) })
        assertEquals(under, same { it.setImageDrawable(null) })
        assertEquals(under, same { it.imageAlpha = 128 })
        assertEquals(under, same { it.scaleType = ImageView.ScaleType.FIT_CENTER })
        assertEquals(under, same({ picture(Color.argb(120, 255, 0, 0), seeThrough = true) }) { })
    }

    /** The picture comes a little closer while it stands (its ken burns): it still covers. */
    @Test fun oneThatComesCloserStillCovers() = assertEquals(listOf(2, 3), same { it.scaleX = 1.1f; it.scaleY = 1.1f; it.translationX = -10f })

    /** The home screen: the stage inside the page, each with its own layers. */
    @Test fun aStageInItCovers() {
        val stage = Layers(page).apply { addView(picture(Color.GREEN).apply { alpha = 0f }); addView(picture(Color.RED)) }
        val frame = lay(Layers(page, Color.BLACK).apply { addView(View(page).apply { setBackgroundColor(Color.BLUE) }); addView(stage) }) as Layers
        assertEquals(listOf(1), frame.painted())
        assertEquals(listOf(1), stage.painted())
        stage.getChildAt(1).alpha = 0.99f
        assertEquals(listOf(0, 1), frame.painted())
    }

    /** With nothing in front the ground is there. */
    @Test fun theGroundIsPaintedWhileNothingCoversIt() {
        val frame = lay(Layers(page, Color.BLACK).apply { addView(picture(Color.RED).apply { alpha = 0f }) }) as Layers
        assertEquals(listOf(-1, 0), frame.painted())
        assertTrue(look(frame).all { it == Color.BLACK })
    }

    private companion object {
        const val W = 320
        const val H = 180
    }
}
