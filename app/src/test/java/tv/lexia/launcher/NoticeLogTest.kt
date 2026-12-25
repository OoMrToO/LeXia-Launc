package tv.lexia.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The bell says a thing once (kullanıcı, 25 Aralık: "sürekli her gün aynı bildirimi atabiliyor"). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class NoticeLogTest {
    private val day = 24 * 60 * 60_000L
    /** Friday 25 December 2026, 20.45 in Türkiye. */
    private val now = 1_798_220_700_000L

    @Test fun aCountdownIsOneThingUntilItsDay() {
        val all = listOf("w", "3", "2", "1").map { NoticeLog.about("rel:/a.jpg:2026-12-28:$it") }.toSet()
        assertEquals(1, all.size)
        val today = NoticeLog.about("rel:/a.jpg:2026-12-28:0")
        assertFalse(today in all)
        // The days after it opened say nothing more.
        assertEquals(all.single(), NoticeLog.about("rel:/a.jpg:2026-12-28"))
        assertEquals(1, listOf("w", "3", "1").map { NoticeLog.about("season:/a.jpg:4:$it") }.toSet().size)
        assertFalse(NoticeLog.about("ep:/a.jpg:2026-12-28:w") == NoticeLog.about("ep:/a.jpg:2027-01-04:w"))
    }

    @Test fun anEpisodeOutIsOneThingWithOrWithoutItsSource() {
        assertEquals(NoticeLog.about("new:/a.jpg:3:16"), NoticeLog.about("ready:/a.jpg:3:16"))
        assertFalse(NoticeLog.about("new:/a.jpg:3:16") == NoticeLog.about("new:/a.jpg:3:17"))
        // A film's own is not an episode's.
        assertEquals("ready:/a.jpg", NoticeLog.about("ready:/a.jpg"))
    }

    @Test fun askedTwiceItIsTheSame() {
        for (id in listOf("ep:/a.jpg:2026-12-28:3", "ep:/a.jpg:2026-12-28:0", "season:/a.jpg:4:w", "season:tv:88:4:2", "new:/a.jpg:3:16", "new:tv:88:3:16", "ready:movie:7",
            "plat:Netflix:/a.jpg", "upd:294", "home", "eptrailer:OWN79aaaaaa", "batch:/a.jpg:3:16")) {
            val once = NoticeLog.about(id)
            assertEquals(id, once, NoticeLog.about(once))
        }
    }

    /** What was read before this version stays read. */
    @Test fun theOldRecordIsUnderstood() {
        val old = JSONObject().put("ep:/a.jpg:2026-12-28:3", now - day).put("ready:/b.jpg:3:16", now - 2 * day).put("soon:/c.jpg:2026-12-20", now - 40 * day)
        val seen = NoticeLog.read(old.toString(), now)
        assertTrue(NoticeLog.about("ep:/a.jpg:2026-12-28:2") in seen)
        assertTrue(NoticeLog.about("new:/b.jpg:3:16") in seen)
        assertEquals("a month old", 2, seen.size)
        assertEquals(seen, NoticeLog.read(NoticeLog.write(seen), now))
        assertEquals(0, NoticeLog.read("bozuk", now).size)
    }

    /** Read today, still there today; tomorrow it is gone; an episode to watch waits three days. */
    @Test fun whatWasReadLeavesTheNextDay() {
        val seen = mapOf("a" to now)
        assertFalse(NoticeLog.over(listOf("a"), seen, now + 2 * 60 * 60_000L))
        assertTrue(NoticeLog.over(listOf("a"), seen, now + 12 * 60 * 60_000L))
        assertFalse("just after midnight", NoticeLog.over(listOf("a"), seen, now + 4 * 60 * 60_000L))
        assertFalse(NoticeLog.over(listOf("a"), seen, now + 2 * day, toWatch = true))
        assertTrue(NoticeLog.over(listOf("a"), seen, now + 4 * day, toWatch = true))
        assertFalse("one of them not read", NoticeLog.over(listOf("a", "b"), seen, now + 9 * day))
    }
}
