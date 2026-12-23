package tv.lexia.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaCinema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

/** "Uyuduğun yer", "Geri al" and the next episode's end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DozeWatchTest {
    private val store = MediaPlaybackStore(ApplicationProvider.getApplicationContext<Context>())
    private val min = 60_000L
    private fun ep(n: Int) = "tt1:1:$n"

    /** Today at [hour] or, when that is still to come, yesterday at it. */
    private fun at(hour: Int): Long {
        val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0) }
        if (c.timeInMillis > System.currentTimeMillis()) c.add(Calendar.DAY_OF_YEAR, -1)
        return c.timeInMillis
    }

    /** Asleep [touch] minutes into episode 1 (45 min each), the series going on by itself until episode 3. */
    private fun night(title: String, start: Long, up: Long = 1_000 * min) {
        DozeWatch.touched(0)
        for (m in 14..44 step 5) DozeWatch.at(store, title, ep(1), m * min, up, up + (m - 14) * min, start + (m - 14) * min)
        for (n in 1..2) {
            DozeWatch.finished(title, ep(n), up)
            store.finish(ep(n))
            val before = (31 + (n - 1) * 45) * min
            for (m in 1..41 step 5) DozeWatch.at(store, title, ep(n + 1), m * min, up, up + before + m * min, start + before + m * min)
            store.save(ep(n + 1), 41 * min, 45 * min)
            store.saveLast(title, ep(n + 1))
        }
    }

    @Test fun `asleep at night, the series goes back to where the remote was last touched`() {
        night("dizi", at(0))
        val doze = store.doze("dizi")
        assertNotNull(doze)
        assertEquals(ep(1), doze!!.mediaKey)
        assertEquals(14 * min, doze.positionMs)
        assertEquals(listOf(ep(1), ep(2)), store.wake("dizi"))
        assertEquals(ep(1), store.last("dizi"))
        assertEquals(14 * min, store.resumePositionMs(ep(1)))
        assertFalse(store.isFinished(ep(1)))
        assertFalse(store.isFinished(ep(2)))
        assertEquals(0L, store.resumePositionMs(ep(3)))
        assertNull(store.doze("dizi"))
    }

    @Test fun `nothing is offered in the afternoon, nor once the series is watched on`() {
        night("gündüz", at(14) - 24 * 60 * min)
        assertNull(store.doze("gündüz"))
        night("devam", at(0))
        assertNotNull(store.doze("devam"))
        val up = 5_000 * min
        DozeWatch.at(store, "devam", ep(3), 41 * min, up, up)
        assertNotNull(store.doze("devam"))
        DozeWatch.at(store, "devam", ep(3), 45 * min, up, up + 4 * min)
        assertNull(store.doze("devam"))
    }

    @Test fun `a mark taken back leaves everything as it was`() {
        store.save("tt9", 40 * min, 100 * min)
        store.saveLast("film", "tt9")
        val back = store.snapshot("film", "tt9")
        store.finish("tt9")
        assertTrue(store.isFinished("tt9"))
        back()
        assertFalse(store.isFinished("tt9"))
        assertEquals(40 * min, store.resumePositionMs("tt9"))
        assertEquals("tt9", store.last("film"))
    }

    @Test fun `the end of the next episode is said with its right ending`() {
        for ((t, said) in listOf((0 to 50) to "00:50'de", (23 to 40) to "23:40'ta", (21 to 0) to "21:00'de", (0 to 0) to "00:00'da",
            (1 to 13) to "01:13'te", (22 to 30) to "22:30'da", (20 to 0) to "20:00'de", (4 to 16) to "04:16'da", (9 to 10) to "09:10'da")) {
            assertEquals(said, LeXiaCinema.clockAt(t.first, t.second))
        }
        LeXiaCinema.nextMinutes = 0
        LeXiaCinema.episodeMs = 0
        assertNull(LeXiaCinema.nextEnds(1, 2))
        LeXiaCinema.episodeMs = 50 * min
        assertTrue(LeXiaCinema.nextEnds(1, 2)!!.endsWith(" biter"))
        LeXiaCinema.episodeMs = 0
    }

    @Test fun `Netflix's place comes through the list and is kept`() {
        val p = Pick.from(org.json.JSONObject().put("title", "Bir Film").put("backdrop", "/a.jpg").put("poster", "/b.jpg").put("id", 5).put("place", 3).put("weeks", 2))
        assertEquals(3, p.place)
        assertEquals(2, p.placeWeeks)
        assertEquals(3, Pick.from(p.toJson()).place)
    }
}
