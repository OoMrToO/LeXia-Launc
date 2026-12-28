package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A fresh install whose code Android brought back (28 Aralık): the lists were looked for once, and with no internet at
 * that moment the empty ones were sent over the good backup.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackupBackTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val code = "LX-7K4P-92QM"

    @Before @After fun wipe() {
        app.getSharedPreferences("lexia_backup", 0).edit().clear().commit()
        Prefs(app).backupChecked = false
        Prefs(app).watchlist = emptyList()
    }

    private fun bring(came: Backup.Came) = Backup.bringBack(app, code) { came }

    @Test fun withoutTheInternetItIsAskedAgainHoweverOften() {
        repeat(30) { assertFalse(bring(Backup.Came.OFFLINE)) }
        assertFalse(Prefs(app).backupChecked)
        assertTrue(bring(Backup.Came.YES))
        assertTrue(Prefs(app).backupChecked)
    }

    @Test fun onceSettledItIsNotAskedAgain() {
        assertTrue(bring(Backup.Came.NONE))
        assertTrue(Backup.bringBack(app, code) { throw AssertionError("asked again") })
    }

    @Test fun oneThatNeverCanBeReadDoesNotStopBackupsForGood() {
        repeat(9) { assertFalse(bring(Backup.Came.BROKEN)) }
        assertTrue(bring(Backup.Came.BROKEN))
    }

    @Test fun nothingIsSentBeforeItCameBack() {
        app.getSharedPreferences("lexia_backup", 0).edit().putString("code", code).commit()
        // Never the real place: a test that reached it would write there.
        assertFalse(Backup.upload(app) { Backup.Came.OFFLINE })
        assertEquals(0L, Backup.lastAt(app))
        assertFalse(Prefs(app).backupChecked)
    }

    @Test fun oneBadRecordDoesNotKeepTheRestAway() {
        val p = Prefs(app)
        val film = Pick("Dune", "", "", "/b.jpg", "", "", "", 8.0, "2021", listOf("Bilim Kurgu"), 155, id = 438631)
        p.watchlist = listOf(film)
        val o = JSONObject(Backup.payload(app, p))
        o.put("watch", JSONArray().put("bozuk").put(o.getJSONArray("watch").get(0)))
        o.put("liked", JSONObject().put("movie:1", 5).put("movie:2", JSONArray(listOf("Dram"))))
        o.put("added", JSONObject().put("movie:1", "dün").put(film.key, 1_700_000_000_000L))
        p.watchlist = emptyList()
        p.liked = emptyMap()
        assertTrue(Backup.apply(app, p, o.toString()))
        assertEquals(listOf("Dune"), p.watchlist.map { it.title })
        assertEquals(setOf("movie:2"), p.liked.keys)
    }
}
