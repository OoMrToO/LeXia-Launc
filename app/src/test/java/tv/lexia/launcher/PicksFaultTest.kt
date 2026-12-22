package tv.lexia.launcher

import android.os.Looper
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 22 Aralık denetimi, C3: a fault while the film list is read left "loading" on, and it was never read again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PicksFaultTest {
    @Test
    fun aFaultWhileReadingTheListFreesTheNextRead() {
        // A home screen not built yet: its settings are missing, so showing the saved list fails.
        val home = Robolectric.buildActivity(MainActivity::class.java).get()
        fun field(name: String) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
        field("ui").set(home, Ui(home))
        PickFile.file(home).writeText("""{"date":"2026-12-22","picks":[{"id":1,"title":"A"}]}""")
        PickFile.wrote(home, JSONObject(PickFile.file(home).readText()))

        val faults = java.util.concurrent.LinkedBlockingQueue<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> faults.add(e) }
        try {
            MainActivity::class.java.getDeclaredMethod("startPicks").apply { isAccessible = true }.invoke(home)
            assertTrue(field("loadingPicks").getBoolean(home))
            // The fault is not hidden: the app's own record still gets it.
            assertTrue(faults.poll(20, java.util.concurrent.TimeUnit.SECONDS) is Exception)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse("the list can be read again", field("loadingPicks").getBoolean(home))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }
}
