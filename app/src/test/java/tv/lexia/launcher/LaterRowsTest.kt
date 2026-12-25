package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Ana ekranın afişleri parça parça gelir (24 Aralık), ve fragman takıldıkça biraz daha çok birikir. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LaterRowsTest {
    private val a = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val page = LinearLayout(a).also { a.setContentView(it) }
    private val rows = List(3) { LinearLayout(a).also { r -> page.addView(LinearLayout(a).also { it.addView(r) }) } }
    private val later = LaterRows(page).also { l -> l.shelves = { rows.map { it.parent as View } } }
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun cards(n: Int, look: String = "") = List(n) { i -> RowFill.Card(KEYS[i], look) { View(a).also { it.isFocusable = true; it.tag = i } } }

    @Test fun aRowGetsOneCardAtOnceAndTheRestWhileTheRemoteRests() {
        later.fill(rows[1], cards(20))
        later.fill(rows[0], cards(20))
        assertEquals(listOf(1, 1), listOf(rows[0].childCount, rows[1].childCount))
        idle(LaterCards.REST_MS + 5 * LaterCards.EVERY_MS)
        assertTrue("the screen's first row first", rows[0].childCount > 4 && rows[1].childCount == 1)
        idle(5_000)
        assertEquals((0 until 20).toList(), (0 until rows[1].childCount).map { rows[1].getChildAt(it).tag })
        assertFalse(later.waiting)
    }

    @Test fun whereTheRemoteGoesNextStandsBeforeIt() {
        later.fill(rows[0], cards(30))
        later.fill(rows[2], cards(30))
        later.near(listOf(rows[0].parent as View))
        assertEquals(LaterRows.SHOWN, rows[0].childCount)
        assertEquals(1, rows[2].childCount)
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        assertTrue(rows[0].getChildAt(9).requestFocus())
        later.near(listOf(rows[0].parent as View))
        assertEquals(10 + LaterRows.SHOWN, rows[0].childCount)
    }

    @Test fun oneChangedCardIsMadeAtOnceAndTheOthersStay() {
        later.fill(rows[0], cards(20))
        idle(5_000)
        val kept = rows[0].getChildAt(12)
        val now = cards(20).toMutableList().also { it[4] = RowFill.Card(KEYS[4], "watched") { View(a) } }
        later.fill(rows[0], now)
        assertEquals(20, rows[0].childCount)
        assertSame(kept, rows[0].getChildAt(12))
        assertFalse(later.waiting)
    }

    @Test fun aNewListWhileTheRemoteIsOnTheRowIsWholeAtOnce() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        later.fill(rows[0], cards(20))
        assertTrue(rows[0].getChildAt(0).requestFocus())
        later.fill(rows[0], cards(20, "new"))
        assertEquals(20, rows[0].childCount)
    }

    @Test fun anEmptiedRowStopsAndNothingComesBehindAnotherPage() {
        later.fill(rows[0], cards(20))
        later.awake(false)
        idle(3_000)
        assertEquals(1, rows[0].childCount)
        later.fill(rows[0], emptyList())
        later.awake(true)
        idle(3_000)
        assertEquals(0, rows[0].childCount)
    }

    @Test fun aTrailerThatStopsAgainGathersMoreEachTime() {
        val c = TrailerBuffer.control()
        val id = PlayerId("t")
        c.onPrepared(id)
        fun starts(seconds: Int, again: Boolean) = c.shouldStartPlayback(LoadControl.Parameters(id, Timeline.EMPTY,
            MediaSource.MediaPeriodId(Any()), 0, seconds * 1_000_000L, 1f, true, again, androidx.media3.common.C.TIME_UNSET, 0))
        assertTrue(starts(2, false))
        assertFalse(starts(3, true)); assertTrue(starts(4, true))
        assertFalse(starts(7, true)); assertTrue(starts(8, true))
        assertFalse(starts(11, true)); assertTrue(starts(12, true))
        assertFalse(starts(11, true)); assertTrue(starts(12, true))
        c.onPrepared(id)
        assertTrue(starts(2, false))
        assertFalse(starts(3, true)); assertTrue(starts(4, true))
    }

    private companion object { val KEYS = List(40) { "film$it" } }
}
