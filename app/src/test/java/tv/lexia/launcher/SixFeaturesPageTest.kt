package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

/** 21 Aralık'ın yenilikleri on their pages: they open, they end, and nothing of them stays behind. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SixFeaturesPageTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20))
            Thread.sleep(20)
        }
    }

    private fun film(n: Int, runtime: Int = 100, kind: String = "movie", scene: String = "/s$n.jpg") = Pick(
        title = if (n % 3 == 2) "Adı iki satıra taşan uzun film $n" else "Film $n", meta = "", overview = "Konu", backdrop = scene, reason = "", trailer = "", logo = "",
        imdb = 5.0 + n % 5, year = "2024", genres = listOf("Dram"), runtime = runtime, poster = "/p$n.jpg", id = 900 + n, kind = kind
    )

    private fun views(v: View): List<View> =
        listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())

    private fun scene(w: Int = 1280, h: Int = 720): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
        val c = Canvas(it)
        c.drawColor(Color.rgb(40, 70, 110))
        val p = android.graphics.Paint()
        p.color = Color.rgb(230, 150, 60)
        c.drawCircle(w * 0.7f, h * 0.4f, h * 0.2f, p)
    }

    @Test fun aPosterOpensAndPutsEverythingBack() {
        File("build/shots").mkdirs()
        // No scene pictures: the page itself opens none (it has no network here), the test opens one by hand.
        val films = List(12) { film(it) }
        File(app.filesDir, "pick.json").writeText(JSONObject()
            .put("picks", JSONArray().apply { films.forEach { put(it.toJson()) } })
            .put("top10", JSONArray().apply { films.forEach { put(it.toJson()) } }).toString())
        ActivityScenario.launch(ExploreActivity::class.java).use { scenario ->
            settle(3000)
            lateinit var opener: OpenPoster
            lateinit var poster: View
            lateinit var line: ViewGroup
            var width = 0
            scenario.onActivity { a ->
                a.onWindowFocusChanged(true)
                opener = ExploreActivity::class.java.getDeclaredField("opener").apply { isAccessible = true }.get(a) as OpenPoster
                views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
                // The first upright poster standing in a sliding row.
                poster = views(a.window.decorView).first { v ->
                    v.getTag(R.id.lexia_pick) != null && v.height > v.width && generateSequence(v.parent) { it.parent }.any { it is HorizontalScrollView }
                }
                views(poster).filterIsInstance<ImageView>().first().setImageBitmap(scene(200, 300))
                var up: View = poster
                while (up.parent !is HorizontalScrollView) up = up.parent as View
                line = up as ViewGroup
                poster.requestFocus()
            }
            settle(600)
            fun open(p: Pick) {
                val open = OpenPoster::class.java.declaredMethods.first { it.name == "openUp" }.apply { isAccessible = true }
                val asked = OpenPoster::class.java.getDeclaredField("asked").apply { isAccessible = true }.getInt(opener)
                open.invoke(opener, p, scene(), 0, asked)
            }
            scenario.onActivity {
                width = line.width
                open(poster.getTag(R.id.lexia_pick) as Pick)
            }
            settle(900)
            scenario.onActivity { a ->
                val card = opener.open
                assertNotNull("the poster did not open", card)
                assertTrue("a wide scene", card!!.width > card.height * 1.7)
                assertEquals("the row was laid out again", width, line.width)
                assertTrue("the neighbours stood still", (0 until line.childCount).any { line.getChildAt(it).translationX != 0f })
                assertTrue("the remote left the poster", poster.isFocused)
                assertEquals("the poster's glow stays under the card", 0f, poster.translationZ, 0f)
                assertEquals("the chosen poster is invisible", 1f, poster.alpha, 0f)
                // Drawing moves a list still gliding: draw once, then look where things stand.
                a.window.decorView.captureRoboImage("build/shots/acilan-afis.png")
                a.window.decorView.viewTreeObserver.dispatchOnPreDraw()
                // TV photo, 22 Aralık: a poster whose name takes two lines stood higher than the others.
                val tops = views(line).filter { it.getTag(R.id.lexia_pick) != null && it !== poster }
                    .map { v -> IntArray(2).also { v.getLocationInWindow(it) }[1] }.toSet()
                assertEquals("posters at different heights: $tops", 1, tops.size)
                val here = IntArray(2).also { poster.getLocationInWindow(it) }
                val there = IntArray(2).also { card.getLocationInWindow(it) }
                assertEquals("the card does not lie over its poster", here[1].toFloat(), there[1].toFloat(), 3f)
                a.window.decorView.captureRoboImage("build/shots/acilan-afis.png")
                line.getChildAt(line.childCount - 1).let { views(it).first { v -> v.isFocusable }.requestFocus() }
            }
            settle(700)
            scenario.onActivity {
                assertNull(opener.open)
                assertEquals("the poster did not come back", 1f, poster.alpha, 0f)
                assertTrue("a neighbour stayed aside", (0 until line.childCount).all { line.getChildAt(it).translationX == 0f })
                val card = OpenPoster::class.java.getDeclaredField("card").apply { isAccessible = true }.get(opener) as View
                assertEquals(View.GONE, card.visibility)
                assertNull("the scene is still held", listOf("scene", "cover").map { OpenPoster::class.java.getDeclaredField(it).apply { isAccessible = true }.get(opener) as ImageView }.firstOrNull { it.drawable != null })
                poster.requestFocus()
            }
            settle(600)
            scenario.onActivity { open(poster.getTag(R.id.lexia_pick) as Pick) }
            settle(900)
            // Down from it: closing, it goes up with its row, and under the showcase's words with it, not over them (25 Aralık).
            scenario.onActivity { a ->
                val card = opener.open!!
                val list = generateSequence(poster.parent) { it.parent }.first { it is android.widget.ScrollView } as View
                val top = IntArray(2).also { list.getLocationInWindow(it) }[1]
                val row = generateSequence<View>(line) { it.parent as? View }.first { it is HorizontalScrollView }
                val below = views(list).first { it.isFocusable && it.getTag(R.id.lexia_pick) != null && IntArray(2).also { p -> it.getLocationInWindow(p) }[1] > IntArray(2).also { p -> row.getLocationInWindow(p) }[1] + row.height }
                below.isFocusableInTouchMode = true
                ShadowChoreographer.setPaused(true)
                ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
                assertTrue(below.requestFocus())
                var least = Int.MAX_VALUE
                var up = Int.MAX_VALUE
                repeat(40) {
                    shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16))
                    a.window.decorView.viewTreeObserver.dispatchOnPreDraw()
                    val r = android.graphics.Rect()
                    if (card.isShown && card.getGlobalVisibleRect(r)) least = minOf(least, r.top)
                    if (card.isShown) up = minOf(up, IntArray(2).also { p -> card.getLocationInWindow(p) }[1])
                }
                ShadowChoreographer.setPaused(false)
                ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(1))
                assertTrue("the row did not go up", up < top)
                assertTrue("the card over the words above the rows: from $least, the rows begin at $top", least >= top)
            }
        }
    }

    @Test fun theAirPlaysOnceAndEnds() {
        File("build/shots").mkdirs()
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val box = FrameLayout(a)
        box.setBackgroundColor(Color.rgb(20, 24, 30))
        a.setContentView(box)
        for (k in FilmMood.Kind.values()) {
            val m = FilmMood(a)
            box.addView(m, FrameLayout.LayoutParams(-1, -1))
            settle(100)
            m.play(k) { true }
            settle(800)
            assertTrue("$k did not start", m.running)
            // Into its full strength, then past its end.
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(4))
            box.captureRoboImage("build/shots/hava-$k.png")
            m.leave()
            repeat(5) {
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
                m.draw(Canvas(Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888)))
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse("$k did not end", m.running)
            assertEquals(View.GONE, m.visibility)
            box.removeView(m)
        }
    }

    @Test fun listemsButtonsSiftTheCards() {
        File("build/shots").mkdirs()
        Prefs(app).watchlist = listOf(film(1, runtime = 80), film(2), film(3, kind = "tv"), film(4, runtime = 85), film(5))
        val open = android.content.Intent(app, WatchHistoryActivity::class.java).putExtra("tab", "list")
        ActivityScenario.launch<WatchHistoryActivity>(open).use { scenario ->
            settle(1500)
            fun cards(a: WatchHistoryActivity) = views(a.window.decorView).mapNotNull { (it.getTag(R.id.lexia_pick) as? Pick)?.title }
            fun press(a: WatchHistoryActivity, text: String) =
                views(a.window.decorView).first { it is TextView && it.isClickable && it.text.toString() == text }.performClick()
            scenario.onActivity { a ->
                assertEquals(5, cards(a).size)
                press(a, "90 dk altı")
            }
            settle(300)
            scenario.onActivity { a ->
                assertEquals(listOf("Film 1", "Film 4"), cards(a))
                a.window.decorView.captureRoboImage("build/shots/listem-suzme.png")
                press(a, "Temizle")
            }
            settle(300)
            scenario.onActivity { a -> assertEquals(5, cards(a).size) }
        }
    }
}
