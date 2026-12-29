package tv.lexia.launcher

import android.content.pm.PackageInstaller
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The list the TV compiles as it installs an update: only ever a help, never in the update's way. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SpeedHintsTest {
    private fun zip(name: String) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { it.putNextEntry(ZipEntry(name)); it.write(ByteArray(500) { 7 }); it.closeEntry() }
    }.toByteArray()

    private fun answer(r: MockResponse): File? = MockWebServer().use { s ->
        s.enqueue(r)
        s.start()
        SpeedHints.fetchFrom(s.url("/apk/app-31.dm").toString(), File.createTempFile("hints", ".dm"))
    }

    @Test fun eachAndroidItsOwnList() {
        assertNull(SpeedHints.fileFor(27))
        assertEquals("/apk/app-28.dm", SpeedHints.fileFor(30))
        assertEquals("/apk/app-31.dm", SpeedHints.fileFor(31))
        assertEquals("/apk/app-31.dm", SpeedHints.fileFor(36))
    }

    @Test fun onlyAWholeListIsTaken() {
        val good = zip("primary.prof")
        assertArrayEquals(good, answer(MockResponse().setBody(Buffer().write(good)))!!.readBytes())
        assertNull(answer(MockResponse().setResponseCode(404)))
        assertNull(answer(MockResponse().setBody("<html>LeXia</html>")))
        assertNull(answer(MockResponse().setBody(Buffer().write(zip("other")))))
        assertNull(answer(MockResponse().setBody(Buffer().write(good.copyOf(good.size / 2)))))
    }

    /** The host said no length: what comes is still measured, or it could fill the TV's disk. */
    @Test fun aListWithoutAnEndIsLeft() {
        val huge = ByteArrayOutputStream().also { o ->
            val noise = java.util.Random(7)
            ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry("primary.prof")); z.write(ByteArray(5 shl 20).also { noise.nextBytes(it) }); z.closeEntry() }
        }.toByteArray()
        assertNull(answer(MockResponse().setChunkedBody(Buffer().write(huge), 64 * 1024)))
    }

    @Test fun onlyARefusalIsPutDownToTheList() {
        assertTrue(SpeedHints.toBlame(PackageInstaller.STATUS_FAILURE_INVALID))
        assertTrue(SpeedHints.toBlame(PackageInstaller.STATUS_FAILURE))
        for (s in listOf(PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_PENDING_USER_ACTION, PackageInstaller.STATUS_FAILURE_ABORTED,
            PackageInstaller.STATUS_FAILURE_STORAGE, PackageInstaller.STATUS_FAILURE_CONFLICT)) assertFalse(SpeedHints.toBlame(s))
    }

    @Test fun aTvThatRefusedItIsAskedWithoutIt() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        SpeedHints.refused(app)
        assertEquals(BuildConfig.BUILD_NO, Prefs(app).hintsRefused)
        // No host is even asked.
        assertNull(SpeedHints.fetch(app, File.createTempFile("hints", ".dm")))
    }

    @Test fun theSettingsRowSaysIt() {
        assertEquals("Tamam", SpeedHints.say(true, false))
        assertEquals("Bekliyor", SpeedHints.say(false, true))
        assertEquals("TV bildirmiyor", SpeedHints.say(false, false))
    }
}
