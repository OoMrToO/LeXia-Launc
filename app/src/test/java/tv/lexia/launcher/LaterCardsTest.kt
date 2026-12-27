package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** What the screen does not show yet comes a little later (24 Aralık), and is never missing when the remote gets there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class LaterCardsTest {
    private lateinit var page: LinearLayout
    private lateinit var later: LaterCards
    private lateinit var screen: org.robolectric.android.controller.ActivityController<Activity>

    @Before fun open() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        screen = Robolectric.buildActivity(Activity::class.java).setup()
        screen.windowFocusChanged(true)
        val a = screen.get()
        page = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        a.setContentView(page)
        later = LaterCards(page)
        idle(50)
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun line() = LinearLayout(page.context).also { page.addView(it) }
    private fun card(line: LinearLayout, n: Int) = { line.addView(View(page.context).apply { tag = n; isFocusable = true; isFocusableInTouchMode = true }, LinearLayout.LayoutParams(40, 40)) }
    private fun row(n: Int, first: Int = 4): LinearLayout = line().also { l -> later.row(l, first, ahead = 3, cards = (0 until n).map { card(l, it) }) }
    private fun tags(l: LinearLayout) = (0 until l.childCount).map { l.getChildAt(it).tag }

    @Test fun theRestComesByItselfInOrder() {
        val l = row(20)
        assertEquals("what shows, at once", 4, l.childCount)
        idle(LaterCards.REST_MS - 60)
        assertEquals("not while the page is still coming up", 4, l.childCount)
        idle(3_000)
        assertEquals((0 until 20).toList(), tags(l))
    }

    @Test fun nothingIsBuiltBehindAnotherPage() {
        val l = row(20)
        screen.windowFocusChanged(false)
        idle(3_000)
        assertEquals("a film page is in front: the main thread is its", 4, l.childCount)
        screen.windowFocusChanged(true)
        idle(LaterCards.REST_MS - 60)
        assertEquals("back in front, after the page has settled", 4, l.childCount)
        idle(3_000)
        assertEquals((0 until 20).toList(), tags(l))
    }

    @Test fun aRemoteOnTheMoveIsNotHeldUp() {
        val l = row(20)
        for (i in 0 until 4) {
            l.getChildAt(i).requestFocus()
            idle(100)
            assertEquals("only what it comes near", maxOf(4, i + 4), l.childCount)
        }
    }

    @Test fun nothingIsMissingWhereTheRemoteGoes() {
        val l = row(20)
        for (i in 0 until 20) {
            assertTrue("card $i", l.getChildAt(i).requestFocus())
            assertEquals(minOf(20, maxOf(4, i + 4)), l.childCount)
        }
        assertEquals((0 until 20).toList(), tags(l))
    }

    @Test fun rowsComeNearToo() {
        val built = ArrayList<LinearLayout>()
        val first = row(12)
        repeat(6) { later.rows(page, ahead = 2, resting = 2) { built.add(row(12)) } }
        assertEquals(1, page.childCount)
        // Rested: two more rows and no further (a page is not built to its end for nothing).
        idle(8_000)
        assertEquals(3, page.childCount)
        assertEquals(listOf(12, 12, 12), (listOf(first) + built).map { it.childCount })
        // The remote goes down: always two rows below it, the one it can go to next with what the screen shows.
        for (r in 1..6) {
            page.getChildAt(r).let { it as LinearLayout }.getChildAt(0).requestFocus()
            assertEquals(minOf(7, r + 3), page.childCount)
            for (k in r..minOf(r + 1, page.childCount - 1)) assertTrue("row $k from $r", (page.getChildAt(k) as LinearLayout).childCount >= 4)
        }
    }

    /** kullanıcı, 27 Aralık: "Satırlar arası gezerken kasma hissiyatı veriyor". Each ▼ made a whole row before the page moved. */
    @Test fun aPressDoesNotWaitForAWholeRow() {
        val rows = ArrayList<LinearLayout>().apply { add(row(12)); add(row(12)) }
        repeat(8) { later.rows(page, ahead = 2, resting = 0) { rows.add(row(12)) } }
        rows[0].getChildAt(0).requestFocus()
        idle(400)
        for (r in 1..6) {
            val had = rows.sumOf { it.childCount }
            assertTrue(rows[r].getChildAt(0).requestFocus())
            assertEquals("row $r: cards made while ▼ waits", 0, rows.sumOf { it.childCount } - had)
            // By the next press the row begun is whole, without a rest.
            idle(200)
            for (k in r..r + 2) assertTrue("row $k is not whole: ${rows[k].childCount}", rows[k].childCount >= 4)
        }
    }

    @Test fun nothingIsMadeWhileAPosterOpens() {
        var opens = true
        later.busy = { opens }
        val l = row(20)
        idle(3_000)
        assertEquals("a card made now would hold the opening up", 4, l.childCount)
        opens = false
        idle(3_000)
        assertEquals(20, l.childCount)
    }

    /** A row that comes while the page rests comes a card at a time; the remote moving finishes it first. */
    @Test fun aRowBegunIsFinishedWhenTheRemoteMoves() {
        val first = row(4)
        later.rows(page, ahead = 1, resting = 5) { row(12) }
        idle(LaterCards.REST_MS + 2 * LaterCards.EVERY_MS + 5)
        val second = page.getChildAt(1) as LinearLayout
        assertTrue("begun: ${second.childCount}", second.childCount in 1..3)
        first.getChildAt(0).requestFocus()
        assertEquals(4, second.childCount)
    }

    @Test fun whatIsSaidLastComesLast() {
        val l = row(6)
        later.last(l) { l.addView(View(page.context).apply { tag = "daha" }) }
        assertEquals(4, l.childCount)
        later.finish(l)
        assertEquals(listOf<Any>(0, 1, 2, 3, 4, 5, "daha"), tags(l))
        val short = row(3)
        later.last(short) { short.addView(View(page.context).apply { tag = "daha" }) }
        assertEquals("nothing waits: at once", listOf<Any>(0, 1, 2, "daha"), tags(short))
    }

    @Test fun anotherPageTakesNothingOfTheOldOne() {
        val l = row(20)
        repeat(3) { later.rows(page, ahead = 2, resting = 3) { row(5) } }
        later.clear()
        idle(5_000)
        l.getChildAt(3).requestFocus()
        assertEquals(4, l.childCount)
        assertEquals(1, page.childCount)
    }

    @Test fun lookingForOneBuildsUntilItIsThere() {
        val l = row(40)
        assertTrue(later.until { l.childCount >= 23 })
        assertTrue("no more than needed: ${l.childCount}", l.childCount in 23..30)
        assertFalse(later.until { false })
        assertEquals(40, l.childCount)
    }

    @Test fun aClosedPageStops() {
        val l = row(20)
        (page.parent as android.view.ViewGroup).removeView(page)
        idle(5_000)
        assertEquals(4, l.childCount)
    }
}
