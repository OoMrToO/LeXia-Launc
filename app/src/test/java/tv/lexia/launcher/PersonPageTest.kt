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

    /** Seven posters end where the photo above them ends; an eighth of the page was empty beside them (25 Aralık). */
    @Test fun aFullRowEndsUnderThePhoto() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        try {
            ActivityScenario.launch<PersonActivity>(Intent(app, PersonActivity::class.java).putExtra("name", "Nuri Bilge Ceylan")).use { scenario ->
                fun settle(n: Int = 20) = repeat(n) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)) }
                scenario.onActivity { a ->
                    settle()
                    val films = Pick.all(org.json.JSONArray((1..9).joinToString(",", "[", "]") { """{"id":$it,"type":"movie","title":"Film $it","poster":"/a$it.jpg"}""" }))
                    PersonActivity::class.java.getDeclaredMethod("show", List::class.java).apply { isAccessible = true }.invoke(a, films)
                    a.window.decorView.findFocus()?.clearFocus()
                    settle()
                    fun box(v: View) = android.graphics.Rect().also { v.getDrawingRect(it); (a.window.decorView as ViewGroup).offsetDescendantRectToMyCoords(v, it) }
                    val posters = all(a.window.decorView).filter { it.getTag(R.id.lexia_pick) != null }.map { box(it) }
                    val row = posters.filter { it.top == posters[0].top }
                    check(row.size == 7) { "${row.size} in a row" }
                    val photo = box(PersonActivity::class.java.getDeclaredField("photo").apply { isAccessible = true }.get(a) as View)
                    check(kotlin.math.abs(row.last().right - photo.right) <= 6) { "the row ends at ${row.last().right}, the photo at ${photo.right}" }
                    check(row.last().bottom <= 990) { "their names stand on the first screen: ${row.last().bottom}" }
                }
            }
        } finally { Net.onlyHosts = null; Img.clear() }
    }

    /** Coming late, with the rows already up, it stood at its whole light behind them until the next step down (25 Aralık). */
    @Test fun aLatePictureComesAsDimAsTheRowsNeed() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val was = Img.fetch
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Img.fetch = { _, _, _, _ -> Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(180, 170, 160)) } }
        try {
            ActivityScenario.launch<PersonActivity>(Intent(app, PersonActivity::class.java).putExtra("name", "Nuri Bilge Ceylan")).use { scenario ->
                fun settle(n: Int = 40) = repeat(n) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)) }
                scenario.onActivity { a ->
                    settle(4)
                    val page = all(a.window.decorView).filterIsInstance<RowPage>().single()
                    (page.getChildAt(0) as ViewGroup).addView(View(a), android.widget.LinearLayout.LayoutParams(100, 4000))
                    settle(2)
                    page.scrollTo(0, 900)
                    val film = Pick.all(org.json.JSONArray("""[{"id":7,"type":"movie","title":"Film","backdrop":"/kisi.jpg","poster":"/afis.jpg"}]"""))
                    PersonActivity::class.java.getDeclaredMethod("showBehind", List::class.java).apply { isAccessible = true }.invoke(a, film)
                    val back = PersonActivity::class.java.getDeclaredField("back").apply { isAccessible = true }.get(a) as ImageView
                    for (i in 0 until 200) if (back.drawable is Fx.Shimmer) settle(1)
                    check(back.drawable !is Fx.Shimmer) { "no picture came" }
                    settle(30)
                    check(kotlin.math.abs(back.alpha - 0.35f) < 0.01f) { "behind the rows at ${back.alpha}" }
                    page.scrollTo(0, 0)
                    check(back.alpha == 1f) { "back at the top: ${back.alpha}" }
                }
            }
        } finally { Img.fetch = was; Net.onlyHosts = null; Img.clear() }
    }
}
