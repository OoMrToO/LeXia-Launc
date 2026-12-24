package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The person page's first screen before TMDB answers: it opens without a crash, the name wears the
 * cinema letter from the start (no jump when the picture comes), the photo's place shows the
 * initials (not an empty grey card), and the picture behind has the film page's cinema colour.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PersonPageTest {

    private fun all(v: View): List<View> =
        listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())

    @Test fun firstScreen() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val intent = Intent(app, PersonActivity::class.java)
            .putExtra("name", "Nuri Bilge Ceylan")
            .putExtra("directing", true)
        ActivityScenario.launch<PersonActivity>(intent).use { scenario ->
            shadowOf(Looper.getMainLooper()).idle()
            scenario.onActivity { a ->
                val views = all(a.window.decorView)
                val texts = views.filterIsInstance<TextView>()
                val name = texts.first { it.text.toString() == "Nuri Bilge Ceylan" }
                check(name.getTag(R.id.lexia_title_font) == true) { "The name should wear the cinema letter at once" }
                check(texts.any { it.text.toString() == "NB" && it.visibility == View.VISIBLE }) { "The initials should stand in the photo's place" }
                val graded = views.filterIsInstance<ImageView>().count { it.colorFilter != null }
                check(graded >= 1) { "The picture behind should have the cinema colour" }
                // Drawn alone: up on the right, where no other shade falls, the corner is darker than the side.
                val shade = views.filterIsInstance<Shade>().single()
                val drawn = Bitmap.createBitmap(shade.width, shade.height, Bitmap.Config.ARGB_8888)
                shade.draw(Canvas(drawn))
                fun cover(x: Float, y: Float) = Color.alpha(drawn.getPixel((x * drawn.width).toInt(), (y * drawn.height).toInt()))
                check(cover(0.99f, 0.01f) > cover(0.99f, 0.3f) + 10) {
                    "The cinema screen's edge should be there: ${cover(0.99f, 0.01f)} against ${cover(0.99f, 0.3f)}"
                }
            }
        }
    }
}
