package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Where a backup is kept (29 Aralık). Its address was one quick hash of an eight-letter code: whoever saw the address
 * could try every code against it in minutes. Now it is made from the slow key, and new codes have twelve letters;
 * a backup kept the old way still comes back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackupPlaceTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val store get() = app.getSharedPreferences("lexia_backup", 0)
    private val short = "LX-7K4P-92QM"
    /** Each with a picture of its own: a title is known by it ([Pick.key]). */
    private fun film(title: String, id: Int) = Pick(title, "", "", "/b$id.jpg", "", "", "", 8.0, "2021", listOf("Bilim Kurgu"), 155, id = id)
    private val film = film("Dune", 438631)

    /** The site: what is kept under each address. [down]: it answers nobody. */
    private val kept = ConcurrentHashMap<String, String>()
    @Volatile private var down = false
    private val site = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val id = request.requestUrl!!.queryParameter("id")!!
                return when {
                    down -> MockResponse().setResponseCode(503)
                    request.method == "GET" -> kept[id]?.let { MockResponse().setBody(it) } ?: MockResponse().setResponseCode(404)
                    request.requestUrl!!.queryParameter("del") == "1" ->
                        if (kept.remove(id) != null) MockResponse() else MockResponse().setResponseCode(404)
                    else -> { kept[id] = request.body.readUtf8(); MockResponse() }
                }
            }
        }
    }

    @Before fun open() {
        site.start()
        Backup.endpoint = site.url("/api/backup").toString()
        clean()
    }

    @After fun close() {
        Backup.endpoint = Net.OLD_SITE + "/api/backup"
        clean()
        site.shutdown()
    }

    private fun clean() {
        store.edit().clear().commit()
        Prefs(app).backupChecked = false
        Prefs(app).watchlist = emptyList()
    }

    /** The address up to 29 Aralık. */
    private fun oldAddress(code: String) =
        MessageDigest.getInstance("SHA-256").digest("lexia-id:$code".toByteArray()).joinToString("") { "%02x".format(it) }

    /** A backup under [code] as LeXia sent it until now: the same lock, the old address. */
    private fun keptTheOldWay(code: String) {
        Prefs(app).watchlist = listOf(film)
        store.edit().putString("code", code).commit()
        assertTrue(Backup.send(app) { kept[oldAddress(code)] = it; true })
        clean()
    }

    @Test fun theAddressDoesNotGiveTheCodeAway() {
        store.edit().putString("code", short).commit()
        Prefs(app).backupChecked = true
        assertTrue(Backup.upload(app))
        assertEquals(1, kept.size)
        assertFalse("one quick hash of the code", kept.containsKey(oldAddress(short)))
        // The site takes only this shape.
        assertTrue(Regex("[0-9a-f]{64}").matches(kept.keys.first()))
    }

    @Test fun oneKeptTheOldWayComesBack() {
        keptTheOldWay(short)
        assertEquals(Backup.Came.YES, Backup.restoreNow(app, short))
        assertEquals(listOf("Dune"), Prefs(app).watchlist.map { it.title })
        // From then on it is kept at the new place, and that is the one read.
        Prefs(app).watchlist = listOf(film, film("Dune 2", 693134))
        assertTrue(Backup.upload(app))
        clean()
        assertEquals(Backup.Came.YES, Backup.restoreNow(app, short))
        assertEquals(listOf("Dune", "Dune 2"), Prefs(app).watchlist.map { it.title })
    }

    /** Nothing at the new place and no answer about the old one is not "there is none": empty lists would go over it. */
    @Test fun anUnansweredOldPlaceIsNotNone() {
        down = true
        assertEquals(Backup.Came.OFFLINE, Backup.restoreNow(app, short))
        down = false
        assertEquals(Backup.Came.NONE, Backup.restoreNow(app, short))
    }

    @Test fun newCodesAreLongAndTheOldOnesStillGood() {
        val done = java.util.concurrent.CountDownLatch(1)
        Backup.start(app) { done.countDown() }
        assertTrue(done.await(30, java.util.concurrent.TimeUnit.SECONDS))
        val code = Backup.code(app)!!
        assertEquals(code, 12, code.removePrefix("LX").count { it.isLetterOrDigit() })
        assertEquals(code, Backup.normalize(code.lowercase().replace("-", " ")))
        assertEquals(short, Backup.normalize("lx 7k4p 92qm"))
        for (bad in listOf("LX-7K4P", "7K4P92QM3F", "LX-7K4P-92QM-3F5T-2", "LX-7K4P-92Q0")) assertEquals(bad, null, Backup.normalize(bad))
        // The long one is never looked for at an address of the quick kind.
        clean()
        val asked = site.requestCount
        assertEquals(Backup.Came.YES, Backup.restoreNow(app, code))
        assertEquals(asked + 1, site.requestCount)
        assertFalse(kept.containsKey(oldAddress(code)))
    }

    @Test fun removingItRemovesBoth() {
        keptTheOldWay(short)
        assertEquals(Backup.Came.YES, Backup.restoreNow(app, short))
        assertTrue(Backup.upload(app))
        assertEquals(2, kept.size)
        down = true
        assertFalse(Backup.delete(app))
        assertNotNull("the code is kept until both are gone", Backup.code(app))
        down = false
        assertTrue(Backup.delete(app))
        assertEquals(0, kept.size)
        // One that was never sent has nothing to remove.
        store.edit().putString("code", short).commit()
        assertTrue(Backup.delete(app))
    }
}
