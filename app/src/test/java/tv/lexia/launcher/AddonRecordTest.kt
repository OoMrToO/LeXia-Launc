package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Eklenti karnesi: each add-on's answers are counted (found, dubbed, how fast); one that keeps
 * answering late is "slow" and not waited for, one that brings dubbed copies is waited for.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AddonRecordTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun recordsCountAndAverage() {
        val m = SourceMemory(app)
        m.addonsAnswered(mapOf("Hızlı" to Triple(3_000L, 4, true), "Yavaş" to Triple(40_000L, 0, false)))
        val r = m.addonRecords()
        assertEquals(1, r.getValue("hızlı").searches)
        assertEquals(1, r.getValue("hızlı").found)
        assertEquals(1, r.getValue("hızlı").dubbed)
        assertEquals(3_000L, r.getValue("hızlı").avgMs)
        assertEquals(0, r.getValue("yavaş").found)
        // One late answer is not enough to call it slow.
        assertFalse(r.getValue("yavaş").slow)
    }

    @Test
    fun aSlowAddonIsNotWaitedForAndADubbingOneIs() {
        val m = SourceMemory(app)
        repeat(3) {
            m.addonsAnswered(mapOf("Hızlı" to Triple(2_000L, 3, true), "Yavaş" to Triple(45_000L, 2, true)))
        }
        assertEquals(setOf("yavaş"), m.slowAddons())
        // Slow ones are not waited for even when they bring dubbed copies.
        assertEquals(setOf("hızlı"), m.dubAddons())
    }

    @Test
    fun theAverageFollowsTheLatest() {
        val m = SourceMemory(app)
        repeat(3) { m.addonsAnswered(mapOf("Site" to Triple(30_000L, 1, false))) }
        assertTrue(m.addonRecords().getValue("site").slow)
        // It got faster: after a few quick answers it is waited for again.
        repeat(4) { m.addonsAnswered(mapOf("Site" to Triple(2_000L, 1, false))) }
        assertFalse(m.addonRecords().getValue("site").slow)
    }

    @Test
    fun nothingAnsweredChangesNothing() {
        val m = SourceMemory(app)
        m.addonsAnswered(emptyMap())
        assertTrue(m.addonRecords().isEmpty())
    }
}
