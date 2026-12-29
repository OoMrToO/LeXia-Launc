package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * 29 Aralık: with "Otomatik güncelleme" on, an update that was refused (or whose question was answered "İptal") was
 * downloaded whole again, over 80 MB, at every return to the home screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class UpdateAgainTest {
    private val c = Robolectric.buildActivity(MainActivity::class.java)
    private val home get() = c.get()
    private val looks = AtomicInteger()
    private val downloads = AtomicInteger()
    private val site = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            private val apk = ByteArray(Updater.MIN_APK_BYTES.toInt() + 10).also { "PK\u0003\u0004".toByteArray().copyInto(it) }
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl!!.encodedPath) {
                "/version.txt" -> { looks.incrementAndGet(); MockResponse().setBody("999999") }
                "/apk/app.apk" -> { downloads.incrementAndGet(); MockResponse().setBody(okio.Buffer().write(apk)) }
                else -> MockResponse().setResponseCode(404)
            }
        }
    }

    @After fun back() {
        Updater.installWaiting()
        try { c.pause().stop().destroy() } catch (_: Throwable) { }
        until("the update's end") { !Updater.busy }
        Net.onlyHosts = null
        for ((name, value) in listOf("url" to null, "status" to "", "latest" to 0, "tries" to 0, "triedBuild" to 0, "restsUntil" to 0L))
            Updater::class.java.getDeclaredField(name).apply { isAccessible = true }.set(Updater, value)
        site.shutdown()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!ok()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            idle()
            Thread.sleep(20)
        }
    }

    /** What every return home does while a new version is out; over once its answer was acted on. */
    private fun returnHome() {
        val before = looks.get()
        (MainActivity::class.java.getDeclaredField("updateCheck").apply { isAccessible = true }.get(home) as Runnable).run()
        until("the look for a new version") { looks.get() > before }
        repeat(25) { idle(); Thread.sleep(20) }
    }

    @Test fun aRefusedUpdateIsNotDownloadedAgainAtEveryReturnHome() {
        site.start()
        Net.onlyHosts = listOf(site.url("/").toString().trimEnd('/'))
        c.create()
        shadowOf(home.packageManager).setCanRequestPackageInstalls(true)
        Prefs(home).autoUpdate = true

        returnHome()
        until("the first download") { Updater.readyForHome }
        assertEquals(1, downloads.get())
        // Handed to Android, which does not take it: LeXia is still the old one.
        assertTrue(Updater.installWaiting())
        until("the end of the first try") { !Updater.busy }

        repeat(3) { returnHome() }
        assertEquals("downloads", 1, downloads.get())

        // Asked for by the owner it goes at once.
        MainActivity::class.java.getDeclaredMethod("startUpdate").apply { isAccessible = true }.invoke(home)
        until("the owner's own try") { downloads.get() == 2 }
    }

    @Test fun itRestsLongerEachTimeButNeverForGood() {
        assertEquals(listOf(25L, 50L, 100L, 200L, 400L, 720L, 720L), (1..7).map { Updater.restMs(it) / 60_000 })
    }
}
