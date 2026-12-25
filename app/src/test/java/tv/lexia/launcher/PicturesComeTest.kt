package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * kullanıcı, 25 Aralık: "hiç bir görsel yüklenmiyor, çok geride kalıyor". What is looked at comes first, a picture that did
 * not come is asked for again while the page is open, and a row keeps the cards that are still right.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PicturesComeTest {
    private val fetch = Img.fetch
    private val asked = mutableListOf<String>()
    private var online = false
    private val picture = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }

    @Before fun hold() {
        Img.clear()
        Img.start = { url, job -> asked += url.substringAfterLast('/'); job.run() }
        Img.fetch = { _, _, _, _ -> if (online) picture else null }
    }

    @After fun letGo() {
        Img.start = null
        Img.fetch = fetch
        Img.clear()
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun page(views: Int): Pair<Activity, List<ImageView>> {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val box = FrameLayout(a)
        val all = List(views) { ImageView(a).also { box.addView(it, 200, 300) } }
        a.setContentView(box)
        idle(50)
        return a to all
    }

    @Test fun whatIsInSightComesFirst() {
        val v = ImageView(Robolectric.buildActivity(Activity::class.java).setup().get())
        fun job(rank: Int, seq: Long, sight: Boolean) = Img.Job(rank, seq, v) {}.also { it.inSight = sight }
        val far = job(2, 1, false)
        val near = job(2, 9, true)
        val under = job(1, 0, true)
        val left = mutableListOf(under, far, near)
        val order = generateSequence { Img.next(left)?.also { left.remove(it) } }.toList()
        assertEquals(listOf(near, far, under), order)
    }

    @Test fun aPictureThatDidNotComeIsAskedAgain() {
        val (a, views) = page(6)
        val answers = mutableListOf<Boolean>()
        views.forEachIndexed { i, v -> Img.load(a, "w342", "/p$i.jpg", 200, v) { answers += it } }
        idle(100)
        assertEquals(List(6) { false }, answers)
        assertEquals(6, asked.size)
        // Still silent: only a few are tried.
        idle(12_100)
        assertEquals(9, asked.size)
        // One comes: all the others are asked at once.
        online = true
        idle(16_000)
        views.forEach { assertSame(picture, Img.bitmapOf(it)) }
        assertEquals(6, answers.count { it })
    }

    @Test fun theInternetBackAsksForAllAtOnce() {
        val (a, views) = page(5)
        views.forEachIndexed { i, v -> Img.load(a, "w342", "/i$i.jpg", 200, v) }
        idle(100)
        online = true
        Img.again()
        idle(500)
        views.forEach { assertSame(picture, Img.bitmapOf(it)) }
        assertEquals(10, asked.size)
        // Nothing is left waiting.
        idle(60_000)
        assertEquals(10, asked.size)
    }

    @Test fun aViewGivenAnotherPictureIsNotAskedForTheOld() {
        val (a, views) = page(1)
        Img.load(a, "w342", "/old.jpg", 200, views[0])
        idle(100)
        Img.load(a, "w342", "", 200, views[0])
        views[0].setImageDrawable(null)
        online = true
        idle(60_000)
        assertNull(views[0].drawable)
        assertEquals(listOf("old.jpg"), asked)
    }

    /** The first letter in the search box: the popular titles there are not built again. */
    @Test fun theFirstLetterLeavesThePopularTitlesAlone() {
        val were = SearchActivity.pool
        SearchActivity.pool = Pick.all(org.json.JSONArray((1..6).joinToString(",", "[", "]") { """{"id":$it,"type":"movie","title":"Film $it","poster":"/s$it.jpg"}""" }))
        val page = Robolectric.buildActivity(SearchActivity::class.java)
        try {
            val a = page.setup().get()
            idle(500)
            fun posters(v: android.view.View): List<android.view.View> = (if (v.getTag(R.id.lexia_pick) != null) listOf(v) else emptyList()) +
                ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { posters(g.getChildAt(it)) } }.orEmpty())
            fun box(v: android.view.View): android.widget.EditText? = v as? android.widget.EditText
                ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { box(g.getChildAt(it)) } }
            val first = posters(a.window.decorView)
            assertEquals(6, first.size)
            box(a.window.decorView)!!.setText("a")
            idle(1_000)
            assertEquals(first, posters(a.window.decorView))
        } finally {
            page.pause().stop().destroy()
            SearchActivity.pool = were
        }
    }

    @Test fun oldFinishesCarryTheirYear() {
        assertEquals("'te", PersonActivity.yearIn("2025"))
        assertEquals("'da", PersonActivity.yearIn("2026"))
        assertEquals("'da", PersonActivity.yearIn("2030"))
        assertEquals("'de", PersonActivity.yearIn("2000"))
        assertEquals("Zendaya", WeekendActivity.shortName("Zendaya"))
        assertEquals("Timothée C.", WeekendActivity.shortName("Timothée Chalamet"))
    }

    @Test fun aRowKeepsTheCardsThatAreStillRight() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val row = LinearLayout(a)
        val films = List(4) { Any() }
        fun cards(vararg look: Pair<Int, String>) = look.map { (i, l) -> RowFill.Card(films[i], l) { FrameLayout(a) } }
        fun now() = List(row.childCount) { row.getChildAt(it) }
        assertEquals(3, RowFill.fill(row, cards(0 to "", 1 to "", 2 to "")))
        val first = now()
        assertEquals(0, RowFill.fill(row, cards(0 to "", 1 to "", 2 to "")))
        assertEquals(first, now())
        // One watched: only that one is made anew.
        assertEquals(1, RowFill.fill(row, cards(0 to "", 1 to "izlendi", 2 to "")))
        assertSame(first[0], row.getChildAt(0))
        assertNotSame(first[1], row.getChildAt(1))
        assertSame(first[2], row.getChildAt(2))
        assertEquals(3, row.childCount)
        // The first gone, a new one at the end.
        assertEquals(1, RowFill.fill(row, cards(1 to "izlendi", 2 to "", 3 to "")))
        assertSame(first[2], row.getChildAt(1))
        // Its picture did not come: made again.
        RowFill.again(row.getChildAt(1))
        assertEquals(1, RowFill.fill(row, cards(1 to "izlendi", 2 to "", 3 to "")))
        assertEquals(3, row.childCount)
        RowFill.fill(row, emptyList())
        assertEquals(0, row.childCount)
    }
}
